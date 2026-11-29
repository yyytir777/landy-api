package com.landy.contractocr.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStage;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;

/** 관리자 검수 결정, 재시도의 검수 대기, 이전 worker 실행, 공용 보존 처리의 문서 전이를 확인한다. */
class ContractOcrDocumentTest {

    private static final Instant NOW = Instant.parse("2026-08-02T10:00:00Z");

    @Test
    @DisplayName("선점·보존·검수 대기 전이는 현재 실행에만 적용되고 보존 결과를 검수 대기로 확정한다")
    void completionMovesCurrentAttemptToReviewRequired() {
        UUID attemptId = UUID.randomUUID();
        ContractOcrDocument document = queued(attemptId);

        document.markProcessing(attemptId);
        assertThat(document.markFinalizing(attemptId)).isTrue();
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.STORING);
        assertThat(document.getAnalysisStage()).isEqualTo(ContractOcrAnalysisStage.STORAGE);
        assertThat(document.getStoredDocumentStatus()).isEqualTo(ContractOcrStoredDocumentStatus.STORING);

        document.markReviewRequired(attemptId, 3);

        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getCurrentAttemptStatus()).isEqualTo(ContractOcrAttemptStatus.SUCCEEDED);
        assertThat(document.getStoredDocumentStatus()).isEqualTo(ContractOcrStoredDocumentStatus.ACTIVE);
        assertThat(document.getWarningCount()).isEqualTo(3);
        assertThat(document.markFailed(attemptId, ContractOcrFailureType.CALLBACK_LOST, true, NOW))
                .isFalse();
    }

    @Test
    @DisplayName("재시도 가능 실패는 재시도 시각(UTC)을, 최종 실패는 재시도 없음을 기록한다")
    void failureRecordsRetryability() {
        UUID retryableAttempt = UUID.randomUUID();
        ContractOcrDocument retryable = queued(retryableAttempt);
        UUID finalAttempt = UUID.randomUUID();
        ContractOcrDocument finalFailure = queued(finalAttempt);

        assertThat(retryable.markFailed(retryableAttempt, ContractOcrFailureType.WORKER_TIMEOUT, true, NOW))
                .isTrue();
        assertThat(finalFailure.markFailed(finalAttempt, ContractOcrFailureType.SOURCE_INVALID, false, NOW))
                .isTrue();

        assertThat(retryable.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.RETRYABLE_FAILED);
        assertThat(retryable.getRetryAvailableAt()).isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        assertThat(retryable.retryAvailableAtInstant()).isEqualTo(NOW);
        assertThat(retryable.getErrorRetryable()).isTrue();
        assertThat(finalFailure.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.FINAL_FAILED);
        assertThat(finalFailure.getRetryAvailableAt()).isNull();
        assertThat(finalFailure.getCurrentAttemptStatus()).isEqualTo(ContractOcrAttemptStatus.FAILED);
    }

    @Test
    @DisplayName("검수 대기로 현재 실행이 끊긴 문서에는 늦게 도착한 이전 callback이 전이하지 못한다")
    void lateCallbackAfterManualReviewIsIgnored() {
        UUID attemptId = UUID.randomUUID();
        ContractOcrDocument document = queued(attemptId);
        document.markProcessing(attemptId);
        document.awaitManualReview();

        document.markProcessing(attemptId);

        assertThat(document.markFinalizing(attemptId)).isFalse();
        assertThat(document.markFailed(attemptId, ContractOcrFailureType.WORKER_TIMEOUT, true, NOW))
                .isFalse();
        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getCurrentAttemptStatus()).isNull();
    }

    @Test
    @DisplayName("재시도의 검수 대기는 실행·오류 컬럼만 비우고 반려 사유는 바꾸지 않는다")
    void awaitManualReviewKeepsRejectionReason() {
        UUID attemptId = UUID.randomUUID();
        ContractOcrDocument document = queued(attemptId);
        document.markFailed(attemptId, ContractOcrFailureType.WORKER_TIMEOUT, true, NOW);
        ReflectionTestUtils.setField(document, "rejectionReason", "UNREADABLE");

        document.awaitManualReview();

        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getAnalysisStage()).isNull();
        assertThat(document.getCurrentAttemptPublicId()).isNull();
        assertThat(document.getErrorType()).isNull();
        assertThat(document.getErrorRetryable()).isNull();
        assertThat(document.getRetryAvailableAt()).isNull();
        assertThat(document.getRejectionReason()).isEqualTo("UNREADABLE");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("관리자 확정 draft는 새 revision을 보존 대기로 올리고 반려 사유를 비운다")
    void stageManualDraftStartsStoringNewRevision(boolean failedAttempt) {
        UUID attemptId = UUID.randomUUID();
        ContractOcrDocument document = queued(attemptId);
        if (failedAttempt) {
            document.markFailed(attemptId, ContractOcrFailureType.WORKER_TIMEOUT, true, NOW);
        }
        ReflectionTestUtils.setField(document, "rejectionReason", "UNREADABLE");
        ReflectionTestUtils.setField(document, "warningCount", 4);

        document.stageManualDraft(3);

        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(document.getCurrentAttemptPublicId()).isNull();
        assertThat(document.getCurrentAttemptStatus()).isNull();
        assertThat(document.getAnalysisStage()).isNull();
        assertThat(document.getErrorType()).isNull();
        assertThat(document.getErrorRetryable()).isNull();
        assertThat(document.getRetryAvailableAt()).isNull();
        assertThat(document.getRejectionReason()).isNull();
        assertThat(document.getDraftRevision()).isEqualTo(3);
        assertThat(document.getWarningCount()).isZero();
        assertThat(document.getStoredDocumentStatus()).isEqualTo(ContractOcrStoredDocumentStatus.STORING);
        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.PENDING);
    }

    @Test
    @DisplayName("반려는 원본 부적합 최종 실패로 제외하고 첫 반려 사유만 남긴다")
    void rejectManuallyDiscardsOnceWithFirstReason() {
        ContractOcrDocument document =
                ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);

        document.rejectManually("UNREADABLE", true, "  서명 부분을 다시 촬영해 주세요.  ");
        document.rejectManually("DUPLICATE", false, "다른 안내");

        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.FINAL_FAILED);
        assertThat(document.getErrorType()).isEqualTo(ContractOcrFailureType.SOURCE_INVALID);
        assertThat(document.getErrorRetryable()).isFalse();
        assertThat(document.getRejectionReason()).isEqualTo("UNREADABLE");
        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.DISCARDED);
        assertThat(document.isResultNotificationSuppressed()).isFalse();
        assertThat(document.getRejectionNotificationMessage()).isEqualTo("서명 부분을 다시 촬영해 주세요.");
    }

    @Test
    @DisplayName("무알림 반려는 첫 사유와 억제 정책을 고정하고 이후 알림 요청으로 바꾸지 않는다")
    void silentRejectionKeepsItsFirstReasonAndPolicy() {
        ContractOcrDocument document =
                ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);

        document.rejectManually("DUPLICATE", false, "보내지 않는 안내");
        document.rejectManually("UNREADABLE", true, "나중 안내");

        assertThat(document.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.FINAL_FAILED);
        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.DISCARDED);
        assertThat(document.getRejectionReason()).isEqualTo("DUPLICATE");
        assertThat(document.isResultNotificationSuppressed()).isTrue();
        assertThat(document.getRejectionNotificationMessage()).isNull();
        assertThatThrownBy(document::awaitManualReview).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("제출되지 않았거나 결정된 문서는 반려·검수 확정하지 않는다")
    void manualDecisionsRejectInvalidStates() {
        ContractOcrDocument uploading =
                ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);
        ReflectionTestUtils.setField(uploading, "analysisStatus", ContractOcrAnalysisStatus.UPLOADING);
        ContractOcrDocument registered =
                ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);
        registered.markRegistered(41L);

        assertThatThrownBy(() -> uploading.rejectManually("UNREADABLE", true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> registered.rejectManually("UNREADABLE", true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> registered.stageManualDraft(1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(registered::awaitManualReview).isInstanceOf(IllegalStateException.class);
        assertThat(uploading.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.PENDING);
        assertThat(uploading.isResultNotificationSuppressed()).isFalse();
        assertThat(registered.getTenantId()).isEqualTo(41L);
        assertThat(registered.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.REGISTERED);
        assertThat(registered.getRejectionReason()).isNull();
        assertThat(registered.isResultNotificationSuppressed()).isFalse();
        assertThat(registered.getDraftRevision()).isZero();
    }

    @Test
    @DisplayName("임차인 등록은 검수 대기·미결정·임차인 미연결 문서만 연결한다")
    void markRegisteredLinksTenantOnce() {
        ContractOcrDocument document =
                ContractOcrLegacyFixtures.reviewRequiredDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L);

        document.markRegistered(41L);

        assertThat(document.getDecisionStatus()).isEqualTo(ContractOcrDecisionStatus.REGISTERED);
        assertThat(document.getTenantId()).isEqualTo(41L);
        assertThatThrownBy(() -> document.markRegistered(42L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("결정이 끝났거나 임차인이 연결된 문서는 제외하지 않는다")
    void discardRejectsDecidedDocuments() {
        ContractOcrDocument registered = queued(UUID.randomUUID());
        ReflectionTestUtils.setField(registered, "analysisStatus", ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        ReflectionTestUtils.setField(registered, "decisionStatus", ContractOcrDecisionStatus.REGISTERED);
        ContractOcrDocument linked = queued(UUID.randomUUID());
        ReflectionTestUtils.setField(linked, "analysisStatus", ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        ReflectionTestUtils.setField(linked, "tenantId", 41L);

        assertThatThrownBy(registered::markDiscarded).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(linked::markDiscarded).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("보관본 활성화·삭제 완료는 문서의 보관 상태를 ACTIVE와 비움으로 바꾼다")
    void storedStatusFollowsStorageCompletion() {
        ContractOcrDocument document = queued(UUID.randomUUID());

        document.markStoredActive();
        assertThat(document.getStoredDocumentStatus()).isEqualTo(ContractOcrStoredDocumentStatus.ACTIVE);
        document.clearStoredDocument();
        assertThat(document.getStoredDocumentStatus()).isNull();
    }

    private ContractOcrDocument queued(UUID attemptId) {
        return ContractOcrLegacyFixtures.queuedDocument(UUID.randomUUID(), UUID.randomUUID(), 7L, 11L, attemptId);
    }
}
