package com.landy.core.auth.implementation;

import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.property.implementation.PropertyAppender;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 전화번호 인증 과정의 사용자 쓰기를 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * SMS 발송과 토큰 발급은 이 커밋 뒤에 일어난다. SOLAPI 왕복 동안 DB 커넥션과 사용자 잠금을 들고 있지 않기 위해서다.
 *
 * <p>전파는 기본값(REQUIRED)이다. 이미 트랜잭션을 연 {@code confirm} 같은 호출자가 부르면 그 트랜잭션에 합류하므로
 * 같은 사용자 잠금 안에서 검증과 쓰기가 이어진다.
 */
@Component
@RequiredArgsConstructor
public class PhoneVerifiedUserWriter {

    private static final String PHONE_UNIQUE_INDEX_NAME = "users_phone_unique";

    private final UserRepository userRepository;
    private final PropertyAppender propertyAppender;
    private final ConstraintViolationClassifier constraintViolationClassifier;
    private final ReviewPhonePolicy reviewPhonePolicy;

    /**
     * 인증번호를 보낼 draft 사용자를 확보한다.
     *
     * <p>최초 조회부터 잠가, 인증이 끝난 뒤 남아 있던 stale DRAFT 요청이 전화번호만 덮어쓰는 일을 막는다.
     */
    @Transactional
    public User provisionDraft(OAuthProvider provider, String email, String phone) {
        requirePhoneNotRegistered(phone);
        Optional<User> existingDraft = userRepository.findActiveByProviderAndEmailForUpdate(provider, email);
        User draft;
        if (existingDraft.isPresent()) {
            User existingUser = existingDraft.get();
            draft = updateDraftUserPhone(existingUser, phone);
        } else {
            draft = createDraftUser(provider, email, phone);
        }
        if (draft.isPhoneVerified()) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
        return draft;
    }

    /**
     * provider가 검증한 번호로 사용자를 승격하거나 새로 만든다.
     *
     * <p>이미 인증이 끝나 있으면 그대로 돌려준다. 승격도 SMS 번호 변경과 같은 사용자 잠금으로 직렬화한다.
     */
    @Transactional
    public User promoteToVerified(OAuthProvider provider, String email, String phone) {
        User existing = userRepository
                .findActiveByProviderAndEmailForUpdate(provider, email)
                .orElse(null);
        if (existing != null && existing.isPhoneVerified()) {
            return existing;
        }

        requirePhoneNotRegistered(phone);
        User target =
                existing != null ? verifyExistingDraft(existing, phone) : createVerifiedUser(provider, email, phone);
        flushPhoneVerification();
        propertyAppender.provisionInitialProperty(target.getUserId());
        return target;
    }

    /** 인증번호 확인이 끝난 사용자를 마감한다. 호출자의 트랜잭션에 합류한다. */
    @Transactional
    public void completeVerification(User user) {
        user.completePhoneVerification();
        flushPhoneVerification();
        propertyAppender.provisionInitialProperty(user.getUserId());
    }

    /** 인증을 마친 다른 사용자가 같은 번호를 쓰면 막는다. 심사용 예약 번호는 심사 계정끼리 함께 쓰므로 검사하지 않는다. */
    @Transactional(readOnly = true)
    public void requirePhoneNotRegistered(String phone) {
        if (reviewPhonePolicy.isReviewPhone(phone)) {
            return;
        }
        if (userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull(phone, UserStatus.DRAFT)) {
            throw BusinessException.of(ErrorCode.PHONE_ALREADY_REGISTERED);
        }
    }

    /**
     * 공급자 신원과 입력 번호를 가진 미인증 가입 초안을 저장한다.
     */
    private User createDraftUser(OAuthProvider provider, String email, String phone) {
        User draftUser = User.builder()
                .provider(provider)
                .email(email)
                .phone(phone)
                .userStatus(UserStatus.DRAFT)
                .build();
        return userRepository.save(draftUser);
    }

    /**
     * 공급자가 검증한 번호로 새 인증 계정을 저장하고, 즉시 발생한 번호 충돌을 업무 오류로 바꾼다.
     */
    private User createVerifiedUser(OAuthProvider provider, String email, String phone) {
        try {
            User verifiedUser = User.builder()
                    .provider(provider)
                    .email(email)
                    .phone(phone)
                    .userStatus(UserStatus.VERIFIED)
                    .build();
            return userRepository.save(verifiedUser);
        } catch (DataIntegrityViolationException e) {
            // IDENTITY 전략은 save 시점에 INSERT할 수 있으므로 flush 이전 충돌도 변환한다.
            throw toPhoneAlreadyRegisteredOrRethrow(e);
        }
    }

    /**
     * 잠금으로 확보한 가입 초안의 번호를 검증된 번호로 교체하고 인증 완료 상태로 전환한다.
     */
    private User verifyExistingDraft(User user, String phone) {
        user.updatePhone(phone);
        user.completePhoneVerification();
        return user;
    }

    /**
     * 아직 미인증인 가입 초안에만 새 번호를 반영해 완료된 계정의 번호 변경을 막는다.
     */
    private User updateDraftUserPhone(User user, String phone) {
        if (user.getUserStatus() != UserStatus.DRAFT) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
        user.updatePhone(phone);
        return user;
    }

    /**
     * 전화번호 인증 쓰기를 즉시 반영해 커밋 시점까지 지연될 번호 중복 오류를 여기서 해석한다.
     */
    private void flushPhoneVerification() {
        try {
            // 커밋까지 지연될 수 있는 전화번호 유니크 위반을 서비스 경계 안에서 도메인 오류로 변환한다.
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw toPhoneAlreadyRegisteredOrRethrow(e);
        }
    }

    /**
     * 전화번호 유니크 제약 위반만 중복 번호 오류로 변환하고 다른 무결성 오류는 그대로 전달한다.
     */
    private RuntimeException toPhoneAlreadyRegisteredOrRethrow(DataIntegrityViolationException exception) {
        if (constraintViolationClassifier.matches(exception, PHONE_UNIQUE_INDEX_NAME)) {
            return BusinessException.of(ErrorCode.PHONE_ALREADY_REGISTERED);
        }
        return exception;
    }
}
