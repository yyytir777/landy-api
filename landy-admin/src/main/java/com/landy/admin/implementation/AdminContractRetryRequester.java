package com.landy.admin.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.global.config.AdminClockConfig;
import com.landy.contractocr.application.dto.ContractOcrDocumentRetryPayload;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.event.ContractOcrSubmittedEvent;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrAdmissionChecker;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/**
 * 이전 attempt에 고정한 관리자 재시도 키로 실패 문서를 수동 검수 대기로 되돌리고 감사 로그를 남긴다. 새 OCR 실행은 만들지 않는다.
 *
 * <p>사용자 앱의 문서 재시도와 같은 영수증 scope·payload 해시·접수 한도·잠금 순서(영수증 → 문서 → 접수 게이트 → job)를 쓰므로
 * 사용자가 같은 문서를 재시도한 기록과 같은 행으로 직렬화된다. 영수증 선점과 상태 전이는 한 트랜잭션이며, 커밋 뒤 검수 요청 알림을
 * 보낸다. 같은 키로 겹친 요청은 영수증으로 재생하고 상태를 바꾸지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminContractRetryRequester {

    private static final String RETRY_SCOPE = "DOCUMENT_RETRY";
    private static final Duration PROCESSING_TTL = Duration.ofDays(7);

    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrJobRepository contractOcrJobRepository;
    private final ContractOcrRequestHasher contractOcrRequestHasher;
    private final ContractOcrIdempotencyExecutor contractOcrIdempotencyExecutor;
    private final ContractOcrAdmissionChecker contractOcrAdmissionChecker;
    private final ContractOcrJobReconciler contractOcrJobReconciler;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 기존 attempt ID를 멱등 키에 고정해 관리자 수동 검수 재시도를 요청한다. 재시도 기준 attempt가 없는 문서는 거절하며 선택적 OCR을 실행하지 않는다. */
    public void requestReviewRetry(Long adminUserId, UUID documentId) {
        // 첫 재시도가 이전 실행 컬럼을 비우므로 같은 문서의 두 번째 요청은 재생이 아니라 재시도 불가가 된다.
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        UUID attemptId = document.getCurrentAttemptPublicId();
        if (attemptId == null) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE);
        }
        Long userId = document.getUserId();
        UUID jobId = document.getJobPublicId();
        String payloadHash =
                contractOcrRequestHasher.hashPayload(new ContractOcrDocumentRetryPayload(jobId, documentId));
        contractOcrIdempotencyExecutor.execute(
                RETRY_SCOPE,
                userId,
                "admin-retry-" + attemptId,
                payloadHash,
                documentId,
                () -> retry(userId, jobId, documentId),
                resourceId -> requireOwned(userId, jobId, resourceId));
        log.info(
                "[AdminContractOcr] 분석 재시도: adminUserId={}, documentId={}, previousAttemptId={}",
                adminUserId,
                documentId,
                attemptId);
    }

    /**
     * 영수증 선점 트랜잭션 안에서 소유 문서를 잠그고 재시도 가능한 실패와 대기 시간을 확인한 뒤 수동 검수 대기로 돌린다. 이미 정원에
     * 포함된 미결정 문서이므로 새 자리를 예약하지 않고 접수 열림·전역 한도만 다시 확인한다.
     */
    private UUID retry(Long userId, UUID jobId, UUID documentId) {
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .filter(candidate -> candidate.getJobPublicId().equals(jobId))
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        if (document.getAnalysisStatus() != ContractOcrAnalysisStatus.RETRYABLE_FAILED) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE);
        }
        if (!document.isRetryableAt(clock.instant())) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_RETRY_NOT_READY);
        }
        contractOcrAdmissionChecker.assertDocumentCapacity(0);
        ContractOcrJob job = contractOcrJobRepository
                .findByJobPublicIdForUpdate(jobId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND));
        Instant now = clock.instant();
        job.markProcessing(now, now.plus(PROCESSING_TTL));
        document.awaitManualReview();
        contractOcrJobReconciler.reconcile(jobId);
        applicationEventPublisher.publishEvent(new ContractOcrSubmittedEvent(jobId, List.of(documentId)));
        return documentId;
    }

    /** 멱등 요청 재생에서도 소유권을 다시 확인한다. 이미 삭제됐거나 다른 업로드의 문서면 문서 없음이다. */
    private UUID requireOwned(Long userId, UUID jobId, UUID documentId) {
        return contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .filter(candidate -> candidate.getJobPublicId().equals(jobId))
                .map(ContractOcrDocument::getDocumentPublicId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }
}
