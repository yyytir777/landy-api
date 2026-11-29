package com.landy.core.translation.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.translation.domain.entity.TranslationAdmissionLock;
import com.landy.core.translation.domain.entity.TranslationProviderCall;
import com.landy.core.translation.infra.persistence.TranslationAdmissionLockRepository;
import com.landy.core.translation.infra.persistence.TranslationCallRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.TranslationRateLimitException;

@Component
public class TranslationAdmission {

    private final TranslationAdmissionLockRepository locks;
    private final TranslationCallRepository calls;
    private final Clock clock;
    private final int perAccountMinute;
    private final int globalDay;
    private final int concurrent;
    private final Duration lease;

    public TranslationAdmission(
            TranslationAdmissionLockRepository locks,
            TranslationCallRepository calls,
            Clock clock,
            @Value("${message-translation.account-per-minute}") int perAccountMinute,
            @Value("${message-translation.global-per-day}") int globalDay,
            @Value("${message-translation.concurrent-calls}") int concurrent,
            @Value("${message-translation.timeout}") Duration providerTimeout) {
        this.locks = locks;
        this.calls = calls;
        this.clock = clock;
        this.perAccountMinute = perAccountMinute;
        this.globalDay = globalDay;
        this.concurrent = concurrent;
        this.lease = providerTimeout.plusSeconds(3);
        if (perAccountMinute < 1 || globalDay < 1 || concurrent < 1) {
            throw new IllegalArgumentException("Translation call limits must be positive");
        }
    }

    @Transactional
    public UUID acquire(Long userId) {
        locks.findById(TranslationAdmissionLock.SINGLETON_ID)
                .orElseThrow(() -> new IllegalStateException("번역 호출 승인 잠금 행이 없습니다."));
        Instant now = clock.instant();
        calls.purgeBefore(now.minus(Duration.ofDays(1)));
        TranslationCallRepository.Usage usage = calls.usage(userId, now.minusSeconds(60), now);
        if (usage.getAccountMinute() >= perAccountMinute) {
            throw new TranslationRateLimitException(Math.ceilDiv(
                    Duration.between(now, usage.getOldestAccountCall().plusSeconds(60))
                            .toMillis(),
                    1000));
        }
        if (usage.getGlobalDay() >= globalDay || usage.getInFlight() >= concurrent) {
            throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
        return calls.save(new TranslationProviderCall(userId, now, now.plus(lease)))
                .getCallId();
    }

    @Transactional
    public void release(UUID permit) {
        calls.release(permit);
    }
}
