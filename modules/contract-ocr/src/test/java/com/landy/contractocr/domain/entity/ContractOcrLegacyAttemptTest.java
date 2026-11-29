package com.landy.contractocr.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrFailureType;

class ContractOcrLegacyAttemptTest {

    private static final Instant NOW = Instant.parse("2026-08-02T10:00:00Z");

    @Test
    @DisplayName("같은 invocation claim만 재생하고 다른 invocation과 만료 claim은 중단한다")
    void claimIsExclusiveAndIdempotent() {
        ContractOcrLegacyAttempt attempt = attempt(NOW.plus(15, ChronoUnit.MINUTES));

        assertThat(attempt.claim("invoke-1", NOW)).isTrue();
        assertThat(attempt.claim("invoke-1", NOW.plusSeconds(1))).isTrue();
        assertThat(attempt.claim("invoke-2", NOW.plusSeconds(1))).isFalse();
        assertThat(attempt.getStatus()).isEqualTo(ContractOcrAttemptStatus.PROCESSING);

        ContractOcrLegacyAttempt expired = attempt(NOW);
        assertThat(expired.claim("invoke-expired", NOW)).isFalse();
    }

    @Test
    @DisplayName("completion 접수 후 failure와 중복 completion은 성공 상태를 역행시키지 않는다")
    void finalizingAndSuccessCannotRegress() {
        ContractOcrLegacyAttempt attempt = attempt(NOW.plusSeconds(60));
        assertThat(attempt.claim("invoke-1", NOW)).isTrue();
        assertThat(attempt.markFinalizing("invoke-1")).isTrue();
        assertThat(attempt.markFailed("invoke-1", ContractOcrFailureType.OPENAI_TIMEOUT, true, NOW.plusSeconds(1)))
                .isFalse();
        assertThat(attempt.markFinalizing("invoke-1")).isFalse();

        attempt.markSucceeded(NOW.plusSeconds(2));

        assertThat(attempt.getStatus()).isEqualTo(ContractOcrAttemptStatus.SUCCEEDED);
        assertThat(attempt.markFailed("invoke-1", ContractOcrFailureType.CALLBACK_LOST, true, NOW.plusSeconds(3)))
                .isFalse();
    }

    @Test
    @DisplayName("시간 초과는 진행 중 실행만 재시도 가능한 실패로 닫고 보존 중·종료 실행은 그대로 둔다")
    void timeoutOnlyClosesRunningAttempts() {
        ContractOcrLegacyAttempt running = attempt(NOW.plusSeconds(60));
        running.claim("invoke-1", NOW);
        running.markTimedOut(ContractOcrFailureType.WORKER_TIMEOUT, NOW.plusSeconds(61));

        ContractOcrLegacyAttempt finalizing = attempt(NOW.plusSeconds(60));
        finalizing.claim("invoke-2", NOW);
        finalizing.markFinalizing("invoke-2");
        finalizing.markTimedOut(ContractOcrFailureType.WORKER_TIMEOUT, NOW.plusSeconds(61));

        assertThat(running.getStatus()).isEqualTo(ContractOcrAttemptStatus.FAILED);
        assertThat(running.getFailureType()).isEqualTo(ContractOcrFailureType.WORKER_TIMEOUT);
        assertThat(running.getRetryable()).isTrue();
        assertThat(finalizing.getStatus()).isEqualTo(ContractOcrAttemptStatus.FINALIZING);
    }

    private ContractOcrLegacyAttempt attempt(Instant deadline) {
        return ContractOcrLegacyFixtures.queuedAttempt(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 7L, deadline);
    }
}
