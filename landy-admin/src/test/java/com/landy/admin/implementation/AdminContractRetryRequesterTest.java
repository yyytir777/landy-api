package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.contractocr.application.dto.ContractOcrDocumentRetryPayload;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.event.ContractOcrSubmittedEvent;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrJobStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.implementation.ContractOcrAdmissionChecker;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/** 관리자 재시도가 사용자 앱 재시도와 같은 영수증·상태 판정·접수 한도·잠금 순서로 문서를 검수 대기로 돌리는지 확인한다. */
@ExtendWith(MockitoExtension.class)
class AdminContractRetryRequesterTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000021");
    private static final UUID JOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final UUID ATTEMPT_ID = UUID.fromString("00000000-0000-0000-0000-000000000022");

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private ContractOcrJobRepository jobRepository;

    @Mock
    private ContractOcrRequestHasher requestHasher;

    @Mock
    private ContractOcrIdempotencyExecutor idempotencyExecutor;

    @Mock
    private ContractOcrAdmissionChecker admissionChecker;

    @Mock
    private ContractOcrJobReconciler jobReconciler;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private AdminContractRetryRequester requester;

    @BeforeEach
    void setUp() {
        requester = new AdminContractRetryRequester(
                documentRepository,
                jobRepository,
                requestHasher,
                idempotencyExecutor,
                admissionChecker,
                jobReconciler,
                eventPublisher,
                Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));
    }

    @Test
    @DisplayName("재시도는 사용자 재시도와 같은 scope·키·payload 해시로 영수증을 선점한다")
    void claimsTheSharedRetryReceipt() {
        ContractOcrDocument failed = failed(NOW.minusSeconds(1));
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .willReturn(Optional.of(failed));
        given(requestHasher.hashPayload(new ContractOcrDocumentRetryPayload(JOB_ID, DOCUMENT_ID)))
                .willReturn("payload-hash");

        requester.requestReviewRetry(99L, DOCUMENT_ID);

        verify(idempotencyExecutor)
                .execute(
                        eq("DOCUMENT_RETRY"),
                        eq(7L),
                        eq("admin-retry-" + ATTEMPT_ID),
                        eq("payload-hash"),
                        eq(DOCUMENT_ID),
                        any(),
                        any());
    }

    @Test
    @DisplayName("재시도 가능한 실패는 접수 한도를 확인한 뒤 job을 다시 열고 문서를 검수 대기로 돌린 다음 검수 요청을 알린다")
    void retryReopensTheJobAndAwaitsManualReview() {
        ContractOcrDocument failed = failed(NOW.minusSeconds(1));
        ContractOcrJob job = AdminContractOcrEntityFixture.job(JOB_ID, 7L, ContractOcrJobStatus.COMPLETED);
        AdminContractOcrEntityFixture.set(job, "resultNotifiedAt", LocalDateTime.of(2026, 9, 28, 0, 0));
        givenRetryRuns(failed);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(failed));
        given(jobRepository.findByJobPublicIdForUpdate(JOB_ID)).willReturn(Optional.of(job));

        requester.requestReviewRetry(99L, DOCUMENT_ID);

        InOrder order = inOrder(documentRepository, admissionChecker, jobRepository, jobReconciler, eventPublisher);
        order.verify(documentRepository).findByDocumentPublicIdForUpdate(DOCUMENT_ID);
        order.verify(admissionChecker).assertDocumentCapacity(0);
        order.verify(jobRepository).findByJobPublicIdForUpdate(JOB_ID);
        order.verify(jobReconciler).reconcile(JOB_ID);
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        order.verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new ContractOcrSubmittedEvent(JOB_ID, List.of(DOCUMENT_ID)));
        assertThat(failed.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.REVIEW_REQUIRED);
        assertThat(failed.getCurrentAttemptPublicId()).isNull();
        assertThat(failed.getRetryAvailableAt()).isNull();
        assertThat(job.getStatus()).isEqualTo(ContractOcrJobStatus.PROCESSING);
        assertThat(job.getResultNotifiedAt()).isNull();
        assertThat(job.getCompletedAt()).isNull();
        assertThat(job.getExpiresAt()).isEqualTo(LocalDateTime.ofInstant(NOW.plus(Duration.ofDays(7)), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("재시도 가능한 실패가 아니거나 재시도 시각 전이면 접수 확인 없이 거절한다")
    void notRetryableOrNotReadyIsRejectedBeforeAdmission() {
        ContractOcrDocument notReady = failed(NOW.plusSeconds(1));
        givenRetryRuns(notReady);
        ContractOcrDocument review = AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID))
                .willReturn(Optional.of(notReady))
                .willReturn(Optional.of(review));

        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_RETRY_NOT_READY);
        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE);
        verifyNoInteractions(admissionChecker, jobRepository, jobReconciler, eventPublisher);
    }

    @Test
    @DisplayName("접수 한도 거절은 재시도 신호 그대로 전달하고 job과 문서를 바꾸지 않는다")
    void admissionRejectionKeepsTheRetrySignal() {
        ContractOcrDocument failed = failed(NOW.minusSeconds(1));
        givenRetryRuns(failed);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(failed));
        ContractOcrRetryableException saturated = new ContractOcrRetryableException(
                ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofSeconds(30));
        doThrow(saturated).when(admissionChecker).assertDocumentCapacity(0);

        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID)).isSameAs(saturated);
        assertThat(failed.getAnalysisStatus()).isEqualTo(ContractOcrAnalysisStatus.RETRYABLE_FAILED);
        verifyNoInteractions(jobRepository, jobReconciler, eventPublisher);
    }

    @Test
    @DisplayName("다른 소유자의 job과 없는 job은 작업 없음이다")
    void missingJobIsNotFound() {
        ContractOcrDocument failed = failed(NOW.minusSeconds(1));
        givenRetryRuns(failed);
        given(documentRepository.findByDocumentPublicIdForUpdate(DOCUMENT_ID)).willReturn(Optional.of(failed));
        given(jobRepository.findByJobPublicIdForUpdate(JOB_ID))
                .willReturn(Optional.of(AdminContractOcrEntityFixture.job(JOB_ID, 8L, ContractOcrJobStatus.COMPLETED)))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("이전 실행이 없는 문서와 없는 문서는 영수증 없이 거절한다")
    void documentWithoutPreviousAttemptOrMissingIsRejected() {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .willReturn(Optional.of(AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L)))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE);
        assertThatThrownBy(() -> requester.requestReviewRetry(99L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        verifyNoInteractions(idempotencyExecutor);
    }

    @Test
    @DisplayName("같은 키의 재생은 소유 문서인지만 다시 확인하고 상태를 바꾸지 않는다")
    @SuppressWarnings("unchecked")
    void replayOnlyRechecksOwnership() {
        ContractOcrDocument failed = failed(NOW.minusSeconds(1));
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .willReturn(Optional.of(failed))
                .willReturn(Optional.of(failed))
                .willReturn(Optional.empty());
        given(requestHasher.hashPayload(any())).willReturn("payload-hash");
        ArgumentCaptor<Function<UUID, UUID>> replay = ArgumentCaptor.forClass(Function.class);

        requester.requestReviewRetry(99L, DOCUMENT_ID);

        verify(idempotencyExecutor)
                .execute(anyString(), any(), anyString(), anyString(), any(), any(), replay.capture());
        assertThat(replay.getValue().apply(DOCUMENT_ID)).isEqualTo(DOCUMENT_ID);
        assertThatThrownBy(() -> replay.getValue().apply(DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        verifyNoInteractions(admissionChecker, jobRepository, jobReconciler, eventPublisher);
    }

    /** 영수증 선점이 처음인 경우처럼 실행기가 넘겨받은 작업을 그 자리에서 실행하게 한다. */
    @SuppressWarnings("unchecked")
    private void givenRetryRuns(ContractOcrDocument document) {
        given(documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .willReturn(Optional.of(document));
        given(requestHasher.hashPayload(any())).willReturn("payload-hash");
        given(idempotencyExecutor.execute(anyString(), any(), anyString(), anyString(), any(), any(), any()))
                .willAnswer(invocation -> ((Supplier<UUID>) invocation.getArgument(5)).get());
    }

    private ContractOcrDocument failed(Instant retryAvailableAt) {
        return AdminContractOcrEntityFixture.retryableFailed(
                DOCUMENT_ID, JOB_ID, 7L, 11L, ATTEMPT_ID, retryAvailableAt);
    }
}
