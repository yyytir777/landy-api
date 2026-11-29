package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * Apple draft 유저의 DB 쓰기를 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * Apple 토큰 교환(외부 HTTP)이 번호 검증과 draft 생성 사이에 들어가므로, 그 앞뒤 DB 작업만 여기서 커밋한다.
 */
@Component
@RequiredArgsConstructor
public class AppleDraftWriter {

    private final UserRepository userRepository;
    private final AppleCredentialRepository appleCredentialRepository;
    private final ReviewPhonePolicy reviewPhonePolicy;

    /** 이미 있는 credential의 draft 전화번호를 바꾼다. 인증 완료와 같은 user 잠금으로 직렬화한다. */
    @Transactional
    public User resumeDraft(AppleCredential credential, String phone) {
        validatePhoneNotRegistered(phone);
        User user = userRepository
                .findActiveByUserIdForUpdate(credential.getUserId())
                .orElseThrow(AppleDraftWriter::authenticationFailed);
        if (user.getProvider() != OAuthProvider.APPLE || user.getUserStatus() != UserStatus.DRAFT) {
            throw authenticationFailed();
        }
        user.updatePhone(phone);
        return user;
    }

    /** 외부 토큰 교환 전에 먼저 막는다. 교환에 성공하고 나서야 번호 충돌을 알면 발급받은 토큰을 되돌려야 한다. */
    @Transactional(readOnly = true)
    public void requirePhoneNotRegistered(String phone) {
        validatePhoneNotRegistered(phone);
    }

    /**
     * 전화번호와 subject 중복을 다시 확인한 뒤 가입 초안과 암호화된 자격 증명을 함께 저장한다. flush로 저장 충돌을 이 작업 안에서 드러낸다.
     */
    @Transactional
    public User createDraft(String subject, String email, String phone, String encryptedRefreshToken) {
        validatePhoneNotRegistered(phone);
        if (appleCredentialRepository.findBySubjectAndDeletedAtIsNull(subject).isPresent()) {
            throw authenticationFailed();
        }
        User draftUser = User.builder()
                .provider(OAuthProvider.APPLE)
                .email(email)
                .phone(phone)
                .userStatus(UserStatus.DRAFT)
                .build();
        User user = userRepository.save(draftUser);
        AppleCredential credential = AppleCredential.create(user.getUserId(), subject, encryptedRefreshToken);
        appleCredentialRepository.save(credential);
        userRepository.flush();
        appleCredentialRepository.flush();
        return user;
    }

    /**
     * 이미 인증한 계정의 전화번호를 재사용하지 못하게 한다. 심사용 예약 번호는 공유를 허용한다.
     */
    private void validatePhoneNotRegistered(String phone) {
        // 심사용 예약 번호는 심사 계정끼리 함께 쓰므로 중복 검사를 하지 않는다(ReviewPhonePolicy).
        if (reviewPhonePolicy.isReviewPhone(phone)) {
            return;
        }
        if (userRepository.existsByPhoneAndUserStatusNotAndDeletedAtIsNull(phone, UserStatus.DRAFT)) {
            throw BusinessException.of(ErrorCode.PHONE_ALREADY_REGISTERED);
        }
    }

    /**
     * 재개할 Apple 계정이나 자격 증명 연결이 유효하지 않을 때 공통 인증 오류를 만든다.
     */
    private static BusinessException authenticationFailed() {
        return BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }
}
