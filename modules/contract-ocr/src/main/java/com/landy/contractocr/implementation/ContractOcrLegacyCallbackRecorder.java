package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrFailureCommand;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.event.ContractOcrLegacyStorageReadyEvent;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

/**
 * 이전 worker callback의 상태 전이를 각각 한 트랜잭션으로 확정한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * S3 artifact 검증은 이 커밋 <b>밖</b>에서 끝낸다. 검증 왕복 동안 attempt·document 행을 잠그지 않기 위해서다.
 * 그래서 커밋 시점에 현재 attempt가 여전히 같은지 다시 확인한다. 잠금은 attempt → 문서 순서를 따른다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyCallbackRecorder {

    private static final Duration RETRY_BACKOFF = Duration.ofMinutes(1);

    private final ContractOcrLegacyAttemptRepository contractOcrLegacyAttemptRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrJobRepository contractOcrJobRepository;
    private final ContractOcrLegacyStoredDocumentWriter contractOcrLegacyStoredDocumentWriter;
    private final ContractOcrLegacyPromotionAppender contractOcrLegacyPromotionAppender;
    private final ContractOcrJobReconciler contractOcrJobReconciler;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final ContractOcrLegacyMetrics contractOcrLegacyMetrics;
    private final ContractOcrKeyFactory contractOcrKeyFactory;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 외부 파일 검증 뒤 현재 attempt와 호출 식별자를 잠금 아래에서 다시 확인한다. 유효한 완료만 보존 outbox로 넘겨 파일 보존 후 상태를 확정하게 한다. */
    @Transactional
    public void acceptCompletion(
            UUID attemptId,
            String invocationId,
            ContractOcrArtifactReference draft,
            int warningCount,
            List<ContractOcrArtifactReference> references) {
        ContractOcrLegacyAttempt attempt = contractOcrLegacyAttemptRepository
                .findByAttemptPublicIdForUpdate(attemptId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(attempt.getDocumentPublicId())
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        // 외부 artifact 검증 중 재시도가 시작됐을 수 있으므로 현재 attempt인지 다시 확인한다.
        if (!attemptId.equals(document.getCurrentAttemptPublicId())) {
            contractOcrLegacyMetrics.recordIgnoredCallback("stale_attempt");
            return;
        }
        if ((attempt.getStatus() == ContractOcrAttemptStatus.FINALIZING
                        || attempt.getStatus() == ContractOcrAttemptStatus.SUCCEEDED)
                && attempt.acceptsCallback(invocationId)) {
            contractOcrLegacyMetrics.recordIgnoredCallback("duplicate_completion");
            return;
        }
        if (!attempt.markFinalizing(invocationId) || !document.markFinalizing(attemptId)) {
            contractOcrLegacyMetrics.recordIgnoredCallback("completion_not_accepted");
            return;
        }
        ContractOcrJob job = loadJob(attempt);
        // DB 완료 처리는 storage outbox로 넘겨 S3 보존 태그 적용과 상태 확정을 재시도 가능하게 만든다.
        String documentPrefix = contractOcrKeyFactory.documentPrefix(
                job.getUserId(),
                job.getJobPublicId().toString(),
                document.getDocumentPublicId().toString());
        contractOcrLegacyStoredDocumentWriter.prepare(
                document.getDocumentPublicId(), document.getUserId(), document.getPropertyId(), documentPrefix);
        contractOcrLegacyPromotionAppender.enqueue(
                job.getJobPublicId(), document.getDocumentPublicId(), attemptId, draft, warningCount, references);
    }

    /** 중복·역순 실패 callback은 무시한다. 비재시도 실패는 제외까지 한 트랜잭션에서 확정하고 결과 알림은 커밋 뒤 회수가 적재한다. */
    @Transactional
    public void recordFailure(UUID attemptId, ContractOcrFailureCommand command) {
        ContractOcrLegacyAttempt attempt = contractOcrLegacyAttemptRepository
                .findByAttemptPublicIdForUpdate(attemptId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(attempt.getDocumentPublicId())
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        if (!attemptId.equals(document.getCurrentAttemptPublicId())) {
            contractOcrLegacyMetrics.recordIgnoredCallback("stale_attempt");
            return;
        }
        Instant now = clock.instant();
        // invocation 일치와 현재 상태 전이를 attempt가 함께 검사해 중복·역순 실패 callback을 무시한다.
        if (!attempt.markFailed(command.invocationId(), command.errorType(), command.retryable(), now)) {
            contractOcrLegacyMetrics.recordIgnoredCallback("failure_not_accepted");
            return;
        }
        if (!document.markFailed(attemptId, command.errorType(), command.retryable(), now.plus(RETRY_BACKOFF))) {
            throw new IllegalStateException("worker failure document 전이에 실패했습니다.");
        }
        // 사용자 결정 화면을 거치지 않는 흐름에서는 비재시도 실패를 서버가 최종 제외까지
        // 확정해야 FINAL_FAILED + PENDING 상태로 복구 책임이 사라지지 않는다.
        if (!command.retryable()) {
            document.markDiscarded();
        }
        // job 재계산이 같은 문서 행을 다시 읽으므로 문서 변경을 먼저 반영한다.
        contractOcrDocumentRepository.flush();
        contractOcrJobReconciler.reconcile(attempt.getJobPublicId());
        // worker는 실패 callback을 다시 보내지 않으므로 알림 적재 실패가 최종 실패 기록을 되돌리면 안 된다.
        // 커밋 뒤 회수가 정산된 미통지 job의 결과를 별도 트랜잭션으로 적재·발송한다.
        if (!command.retryable()) {
            applicationEventPublisher.publishEvent(new ContractOcrLegacyStorageReadyEvent());
        }
    }

    /** 완료 산출물의 보관 경로를 만들 때 필요한 기존 업로드 소유자와 식별자를 조회한다. */
    private ContractOcrJob loadJob(ContractOcrLegacyAttempt attempt) {
        // attempt는 생성 시 작업 소유자를 그대로 복사했으므로 소유자 조건을 더해도 같은 작업을 찾는다.
        return contractOcrJobRepository
                .findByJobPublicIdAndUserIdAndDeletedAtIsNull(attempt.getJobPublicId(), attempt.getUserId())
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND));
    }
}
