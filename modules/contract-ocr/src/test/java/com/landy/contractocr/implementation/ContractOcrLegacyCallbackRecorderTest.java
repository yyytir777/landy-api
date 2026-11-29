package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.contractocr.ContractOcrLegacyFixtures;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.event.ContractOcrLegacyStorageReadyEvent;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

@ExtendWith(MockitoExtension.class)
class ContractOcrLegacyCallbackRecorderTest {

    private static final Instant NOW = Instant.parse("2026-08-15T01:00:00Z");
    private static final ContractOcrArtifactReference DRAFT = new ContractOcrArtifactReference("draft", "v1", "sha");

    @Mock
    private ContractOcrLegacyAttemptRepository attemptRepository;

    @Mock
    private ContractOcrDocumentRepository documentRepository;

    @Mock
    private ContractOcrJobRepository jobRepository;

    @Mock
    private ContractOcrLegacyStoredDocumentWriter storedDocumentWriter;

    @Mock
    private ContractOcrLegacyPromotionAppender promotionAppender;

    @Mock
    private ContractOcrJobReconciler contractOcrJobReconciler;

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    @Mock
    private ContractOcrLegacyMetrics metrics;

    private ContractOcrLegacyCallbackRecorder callbackRecorder;
    private final UUID jobId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        // 상태 전이의 트랜잭션 경계는 recorder의 @Transactional이 소유한다.
        // 단위 테스트는 프록시 없이 실제 recorder를 엮어 전이 판정을 그대로 검증한다.
        callbackRecorder = new ContractOcrLegacyCallbackRecorder(
                attemptRepository,
                documentRepository,
                jobRepository,
                storedDocumentWriter,
                promotionAppender,
                contractOcrJobReconciler,
                applicationEventPublisher,
                metrics,
                new ContractOcrKeyFactory(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    // 재시도 불가 실패는 같은 트랜잭션에서 DISCARDED로 닫고(FINAL_FAILED+PENDING로 남기지 않는다),
    // 재시도 가능 실패는 관리자 재시도를 위해 PENDING으로 남긴다. 결과 알림은 실패 기록과 분리해
    // 커밋 뒤 공용 회수가 적재하므로, 재시도 불가 실패만 회수 이벤트를 발행한다.
    @ParameterizedTest(name = "{0} retryable={1} -> {2}/{3}")
    @CsvSource({"SOURCE_INVALID,false,FINAL_FAILED,DISCARDED", "WORKER_TIMEOUT,true,RETRYABLE_FAILED,PENDING"})
    void failureCallbackTransitionsDocumentByRetryability(
            ContractOcrFailureType failureType,
            boolean retryable,
            ContractOcrAnalysisStatus expectedAnalysis,
            ContractOcrDecisionStatus expectedDecision) {
        ContractOcrLegacyAttempt attempt = processingAttempt();
        ContractOcrDocument document = processingDocument();
        given(attemptRepository.findByAttemptPublicIdForUpdate(attemptId)).willReturn(Optional.of(attempt));
        given(documentRepository.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(document));

        callbackRecorder.recordFailure(attemptId, new ContractOcrFailureCommand(1, "invoke-1", failureType, retryable));

        assertThat(document.getAnalysisStatus()).isEqualTo(expectedAnalysis);
        assertThat(document.getDecisionStatus()).isEqualTo(expectedDecision);
        assertThat(attempt.getStatus()).isEqualTo(ContractOcrAttemptStatus.FAILED);
        // job 재계산이 같은 문서 행을 다시 읽기 전에 문서 변경을 반영한다.
        InOrder order = inOrder(documentRepository, contractOcrJobReconciler);
        order.verify(documentRepository).flush();
        order.verify(contractOcrJobReconciler).reconcile(jobId);
        verify(applicationEventPublisher, times(retryable ? 0 : 1))
                .publishEvent(new ContractOcrLegacyStorageReadyEvent());
    }

    @Test
    @DisplayName("현재 실행이 아닌 실패 callback은 문서·Job을 바꾸지 않는다")
    void staleFailureIsIgnored() {
        ContractOcrLegacyAttempt attempt = processingAttempt();
        ContractOcrDocument document =
                ContractOcrLegacyFixtures.processingDocument(documentId, jobId, 7L, 11L, UUID.randomUUID());
        given(attemptRepository.findByAttemptPublicIdForUpdate(attemptId)).willReturn(Optional.of(attempt));
        given(documentRepository.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(document));

        callbackRecorder.recordFailure(
                attemptId, new ContractOcrFailureCommand(1, "invoke-1", ContractOcrFailureType.WORKER_TIMEOUT, true));

        assertThat(attempt.getStatus()).isEqualTo(ContractOcrAttemptStatus.PROCESSING);
        verify(metrics).recordIgnoredCallback("stale_attempt");
        verify(documentRepository, never()).flush();
        verifyNoInteractions(contractOcrJobReconciler, applicationEventPublisher);
    }

    @Test
    @DisplayName("이미 보존 단계로 넘어간 같은 invocation의 완료 callback은 중복으로 무시한다")
    void duplicateCompletionIsIgnored() {
        ContractOcrLegacyAttempt attempt = processingAttempt();
        attempt.markFinalizing("invoke-1");
        ContractOcrDocument document = processingDocument();
        given(attemptRepository.findByAttemptPublicIdForUpdate(attemptId)).willReturn(Optional.of(attempt));
        given(documentRepository.findByDocumentPublicIdForUpdate(documentId)).willReturn(Optional.of(document));

        callbackRecorder.acceptCompletion(attemptId, "invoke-1", DRAFT, 0, List.of(DRAFT));

        verify(metrics).recordIgnoredCallback("duplicate_completion");
        verify(promotionAppender, never()).enqueue(any(), any(), any(), any(), anyInt(), any());
        verify(storedDocumentWriter, never()).prepare(any(), any(), any(), anyString());
    }

    private ContractOcrLegacyAttempt processingAttempt() {
        ContractOcrLegacyAttempt attempt =
                ContractOcrLegacyFixtures.queuedAttempt(attemptId, documentId, jobId, 7L, NOW.plusSeconds(3600));
        attempt.claim("invoke-1", NOW);
        return attempt;
    }

    private ContractOcrDocument processingDocument() {
        return ContractOcrLegacyFixtures.processingDocument(documentId, jobId, 7L, 11L, attemptId);
    }
}
