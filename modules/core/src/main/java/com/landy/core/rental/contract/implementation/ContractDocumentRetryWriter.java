package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.event.ContractSubmittedEvent;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;

/**
 * 실패 문서의 검수 재요청을 멱등하게 접수해 수동 검수 대기로 되돌린다.
 * 트랜잭션은 {@link ContractIdempotencyReceiptStore}가 영수증 선점과 함께 소유한다.
 */
@Component
@RequiredArgsConstructor
public class ContractDocumentRetryWriter {

    private final UsageAllowanceManager usageAllowanceManager;

    private final ContractDocumentReader documents;
    private final ContractRequestHasher requestHasher;
    private final ContractIdempotencyExecutor idempotencyExecutor;

    private static final Duration PROCESSING_TTL = Duration.ofDays(7);
    private final ContractDocumentRepository documentRepository;
    private final ContractJobRepository jobRepository;
    private final ContractSourceRepository sourceRepository;
    private final ContractWorkflowMapper mapper;
    private final ContractAdmissionChecker contractAdmissionChecker;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final ContractJobReconciler contractJobReconciler;

    /** 소유 문서를 잠그고 재시도 가능한 실패와 대기 시간을 확인한 뒤 수동 검수 대기로 돌린다. 기존 정원은 재사용하고 새 분석 attempt는 만들지 않는다. */
    public ContractDocumentSnapshot retry(Long userId, UUID jobId, UUID documentId) {
        usageAllowanceManager.lockAccount(userId);
        ContractDocument document = documentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .filter(candidate -> candidate.getJobPublicId().equals(jobId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        if (document.getAnalysisStatus() != ContractAnalysisStatus.RETRYABLE_FAILED) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE);
        }
        if (!document.isRetryableAt(clock.instant())) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_RETRY_NOT_READY);
        }
        // 제출된 PENDING 문서는 실패 중에도 정원에 포함되므로 재시도에 새 자리를 예약하지 않는다.
        contractAdmissionChecker.assertDocumentCapacity(0);
        ContractJob job = jobRepository
                .findByJobPublicIdForUpdate(jobId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND));
        List<ContractSource> sources =
                sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(documentId);
        Instant now = clock.instant();
        job.markProcessing(now, now.plus(PROCESSING_TTL));
        document.awaitManualReview();
        contractJobReconciler.reconcile(jobId);
        eventPublisher.publishEvent(new ContractSubmittedEvent(jobId, List.of(documentId)));
        return mapper.toDocument(document, sources);
    }

    /** 문서 재시도 요청을 사용자·키·요청 내용으로 선점하고, 같은 요청은 현재 문서 상태로 재생한다. */
    public ContractDocumentSnapshot request(
            Long userId, String jobIdValue, String documentIdValue, String idempotencyKey) {
        UUID jobId = ContractIdentifiers.parse(jobIdValue);
        UUID documentId = ContractIdentifiers.parse(documentIdValue);
        RetryIdempotencyPayload payload = new RetryIdempotencyPayload(jobId, documentId);
        String payloadHash = requestHasher.hashPayload(payload);
        return idempotencyExecutor.execute(
                "DOCUMENT_RETRY",
                userId,
                idempotencyKey,
                payloadHash,
                documentId,
                () -> retry(userId, jobId, documentId),
                resourceId -> documents.loadDocument(userId, jobId, resourceId));
    }

    private record RetryIdempotencyPayload(UUID jobId, UUID documentId) {}
}
