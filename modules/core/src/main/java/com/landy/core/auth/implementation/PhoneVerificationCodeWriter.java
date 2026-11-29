package com.landy.core.auth.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.PhoneVerification;
import com.landy.core.auth.infra.persistence.PhoneVerificationRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** SMS 발송 후 최신 가입 상태를 확인하고, 사용자별 인증코드 교체를 하나의 트랜잭션으로 처리한다. */
@Component
@RequiredArgsConstructor
public class PhoneVerificationCodeWriter {

    private final PhoneVerificationRepository phoneVerificationRepository;
    private final UserRepository userRepository;
    private final Clock clock;

    /** 인증 완료·번호 변경과 같은 user 행을 잠가, 뒤늦게 완료된 발송이 현재 인증 상태를 덮어쓰지 않게 한다. */
    @Transactional
    public void replaceCode(Long userId, String phone, String code, long ttlMillis) {
        User user = userRepository
                .findActiveByUserIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.USER_NOT_FOUND));
        if (user.getUserStatus() != UserStatus.DRAFT || phone == null || !phone.equals(user.getPhone())) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }

        LocalDateTime currentTime = now();
        Optional<PhoneVerification> activeVerification = phoneVerificationRepository.findActiveByUserId(userId);
        activeVerification.ifPresent(verification -> verification.markDeleted(currentTime));

        // IDENTITY INSERT 전에 비활성화를 반영해 사용자별 활성 코드 유니크 제약을 지킨다.
        phoneVerificationRepository.flush();

        LocalDateTime expiresAt = currentTime.plus(Duration.ofMillis(ttlMillis));
        PhoneVerification verification = PhoneVerification.create(userId, phone, code, expiresAt);
        phoneVerificationRepository.save(verification);
    }

    /**
     * 인증코드 만료와 비활성화 시각을 주입된 Clock의 시간대로 계산한다.
     */
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(Instant.now(clock), clock.getZone());
    }
}
