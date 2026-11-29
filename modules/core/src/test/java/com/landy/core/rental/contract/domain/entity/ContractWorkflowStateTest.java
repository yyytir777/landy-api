package com.landy.core.rental.contract.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.fixture.ContractDocumentStateFixture;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;
import com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class ContractWorkflowStateTest {

    private static final Instant NOW = Instant.parse("2026-08-02T10:00:00Z");

    @Test
    @DisplayName("discard는 검토·재시도·최종 실패 상태에서만 허용하고 재호출은 같은 결과를 유지한다")
    void discardGuardIsStable() {
        ContractDocument processing = ContractDocumentStateFixture.queued(document(), UUID.randomUUID());
        assertThatThrownBy(processing::markDiscarded).isInstanceOf(IllegalStateException.class);

        ContractDocument reviewRequired = ContractDocumentStateFixture.reviewRequired(document(), UUID.randomUUID(), 0);

        reviewRequired.markDiscarded();
        reviewRequired.markDiscarded();

        assertThat(reviewRequired.getAnalysisStatus()).isEqualTo(ContractAnalysisStatus.REVIEW_REQUIRED);
        assertThat(reviewRequired.getDecisionStatus()).isEqualTo(ContractDecisionStatus.DISCARDED);
    }

    @Test
    @DisplayName("retry는 완료 Job을 즉시 PROCESSING으로 되돌린다")
    void retryReopensCompletedJob() {
        ContractJob job = ContractJob.create(UUID.randomUUID(), 7L, 11L, NOW, NOW.plusSeconds(60));
        job.markCompleted(NOW.plusSeconds(1), NOW.plus(30, ChronoUnit.DAYS));

        job.markProcessing(NOW.plusSeconds(2), NOW.plus(7, ChronoUnit.DAYS));

        assertThat(job.getStatus()).isEqualTo(ContractJobStatus.PROCESSING);
        assertThat(job.completedAtInstant()).isNull();
    }

    @Test
    @DisplayName("idempotency receipt는 같은 payload를 재생하고 다른 payload를 충돌 처리하며 24시간 뒤 만료된다")
    void idempotencyReceiptReplayConflictAndExpiry() {
        UUID resourceId = UUID.randomUUID();
        ContractIdempotencyReceipt receipt = ContractIdempotencyReceipt.create(
                "JOB_CREATE", 7L, resourceId, "key-hash", "payload-a", resourceId, NOW.plusSeconds(86_400));

        assertThat(receipt.replay("payload-a")).isEqualTo(resourceId);
        assertThatThrownBy(() -> receipt.replay("payload-b"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        assertThat(receipt.isExpired(NOW.plusSeconds(86_399))).isFalse();
        assertThat(receipt.isExpired(NOW.plusSeconds(86_400))).isTrue();
    }

    @Test
    @DisplayName("storage outbox는 일시 실패 후 재선점되어 성공 상태로 수렴한다")
    void storageOutboxRetriesUntilSuccess() {
        ContractStorageOutboxEvent event = ContractStorageOutboxEvent.purge(
                UUID.randomUUID(), "{\"prefix\":\"stored/users/7/documents/1/\"}", NOW);
        event.claim(NOW);
        event.fail(NOW.plusSeconds(1), "S3_TIMEOUT", "timeout", NOW.plusSeconds(31));

        assertThat(event.getStatus()).isEqualTo(ContractStorageOutboxStatus.FAILED);
        assertThat(event.availableAtInstant()).isEqualTo(NOW.plusSeconds(31));

        event.claim(NOW.plusSeconds(31));
        event.succeed(NOW.plusSeconds(32));

        assertThat(event.getStatus()).isEqualTo(ContractStorageOutboxStatus.SUCCEEDED);
        assertThat(event.getAttempts()).isEqualTo(2);
    }

    // 관리자 수동 draft 확정도 같은 검수 대기 전이로 attempt를 끊는다. 그 전이의 일치는 landy-admin이,
    // 끊긴 문서에 늦게 도착한 이전 callback이 전이하지 못하는지는 contract-ocr가 검증한다.
    @Test
    @DisplayName("검수 대기 전이는 이전 OCR 실행 컬럼을 비워 늦은 callback의 현재 실행 확인을 끊는다")
    void manualReviewClearsOldAttemptFence() {
        UUID attemptId = UUID.randomUUID();
        ContractDocument document = ContractDocumentStateFixture.processing(document(), attemptId);

        document.awaitManualReview();
        document.markRegistered(41L);

        assertThat(ContractDocumentStateFixture.currentAttemptId(document)).isNull();
        assertThat(ContractDocumentStateFixture.currentAttemptStatus(document)).isNull();
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getDecisionStatus()).isEqualTo(ContractDecisionStatus.REGISTERED);
        assertThat(document.getTenantId()).isEqualTo(41L);
    }

    private ContractDocument document() {
        return ContractDocument.create(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L, 0);
    }
}
