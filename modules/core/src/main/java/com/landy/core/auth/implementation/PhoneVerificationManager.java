package com.landy.core.auth.implementation;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.PhoneVerification;
import com.landy.core.auth.infra.persistence.PhoneVerificationRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 전화번호 인증 발송·확인을 조율하고, SMS 호출과 사용자·인증코드 트랜잭션의 경계를 분리한다.
 *
 * <p>App Store 심사용 예약 번호는 {@link ReviewPhonePolicy}에 따라 SMS 없이 고정 인증번호로 인증한다.
 */
@Component
@RequiredArgsConstructor
public class PhoneVerificationManager {

    private static final int CODE_LENGTH = 6;
    private static final long ttlMillis = 180000; // 3분

    private final PhoneVerificationRepository phoneVerificationRepository;
    private final PhoneVerificationCodeWriter phoneVerificationCodeWriter;
    private final UserRepository userRepository;
    private final VerificationSmsGateway verificationSmsGateway;
    private final ReviewPhonePolicy reviewPhonePolicy;
    private final PhoneVerifiedUserWriter phoneVerifiedUserWriter;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    /** 가입 상태와 발송한 코드의 소유자를 같은 user 잠금 안에서 확인하고 인증을 마감한다. */
    public User confirm(Long userId, ConfirmPhoneVerificationCommand command) {
        User user = activeDraftUser(userId);
        phoneVerifiedUserWriter.requirePhoneNotRegistered(user.getPhone());
        PhoneVerification verification = activeVerification(user.getUserId());
        validateVerification(verification, user.getPhone(), command);
        phoneVerifiedUserWriter.completeVerification(user);
        LocalDateTime deletedAt = now();
        verification.markDeleted(deletedAt);
        return user;
    }

    /**
     * 인증이 완료된 계정이 번호 인증 초안 흐름을 다시 진행하지 못하게 한다.
     */
    public void requireDraft(User user) {
        if (user.getUserStatus() != UserStatus.DRAFT) throw BusinessException.of(ErrorCode.INVALID_REQUEST);
    }

    /**
     * 일반 번호에는 SMS를 보내고 심사용 번호에는 고정 코드를 적용한 뒤, 실제 발송 번호의 코드를 저장한다. 발송 실패 시 새 코드를 저장하지 않는다.
     */
    public void sendVerificationCode(User user) {
        String phone = user.getPhone();
        String code;
        if (reviewPhonePolicy.isReviewPhone(phone)) {
            // 예약 번호는 실제 수신자가 없는 대역이라 SMS 없이 고정 인증번호를 저장한다.
            code = reviewPhonePolicy.reviewCode();
        } else {
            code = generateCode();
            verificationSmsGateway.sendVerificationCode(phone, code);
        }
        // 실제 발송 번호를 전달하고, 발송 중 번호 변경·인증 완료 여부는 새 트랜잭션에서 재확인한다.
        phoneVerificationCodeWriter.replaceCode(user.getUserId(), phone, code, ttlMillis);
    }

    /**
     * 인증 완료 대상 사용자를 잠그고 아직 초안인지 확인해 번호 변경과 인증 완료를 직렬화한다.
     */
    private User activeDraftUser(Long userId) {
        User user = userRepository
                .findActiveByUserIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.USER_NOT_FOUND));

        if (user.getUserStatus() != UserStatus.DRAFT) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }

        return user;
    }

    /**
     * 사용자의 현재 코드를 읽어 유효기간을 확인하고 만료된 코드는 인증 증명으로 받지 않는다.
     */
    private PhoneVerification activeVerification(Long userId) {
        PhoneVerification verification = phoneVerificationRepository
                .findActiveByUserId(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PHONE_VERIFICATION_EXPIRED));
        if (verification.isActive(now())) {
            return verification;
        }
        LocalDateTime deletedAt = now();
        verification.markDeleted(deletedAt);
        throw BusinessException.of(ErrorCode.PHONE_VERIFICATION_EXPIRED);
    }

    /**
     * 현재 전화번호와 입력 코드가 모두 일치해야 인증을 인정해 번호 변경 전 코드를 재사용하지 못하게 한다.
     */
    private void validateVerification(
            PhoneVerification verification, String phone, ConfirmPhoneVerificationCommand command) {
        // 번호 변경 이전 코드나 발송 번호를 알 수 없는 기존 코드는 현재 번호의 소유 증명이 될 수 없다.
        if (!verification.matchesPhone(phone) || !verification.getCode().equals(command.code())) {
            throw BusinessException.of(ErrorCode.PHONE_VERIFICATION_INVALID);
        }
    }

    /**
     * 앞자리 0을 포함할 수 있는 여섯 자리 임의 인증번호를 생성한다.
     */
    private String generateCode() {
        int bound = (int) Math.pow(10, CODE_LENGTH);
        int generatedCode = secureRandom.nextInt(bound);
        return String.format("%0" + CODE_LENGTH + "d", generatedCode);
    }

    /**
     * 인증코드의 유효기간 판정에 쓰는 현재 시각을 주입된 Clock으로 읽는다.
     */
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(Instant.now(clock), clock.getZone());
    }
}
