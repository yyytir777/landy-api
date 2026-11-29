package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.event.ContractSubmittedEvent;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/** 외부 원본 검증을 마친 업로드 작업의 제출(원본 버전 고정·검수 대기 전환·보존 요청·제출 이벤트)을 잠금 아래에서 기록한다. 제출 멱등 영수증의 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class ContractSubmissionWriter {

    private final UsageAllowanceManager usageAllowanceManager;

    private static final Duration PROCESSING_TTL = Duration.ofDays(7);
    private final ContractJobReader reader;
    private final ContractJobRepository jobRepository;
    private final ContractDocumentRepository documentRepository;
    private final ContractSourceRepository sourceRepository;
    private final ContractAdmissionChecker contractAdmissionChecker;
    private final ApplicationEventPublisher eventPublisher;
    private final ContractStorageOutboxAppender contractStorageOutboxAppender;
    private final ContractJobReconciler contractJobReconciler;
    private final Clock clock;

    /** 외부 원본 검증 후 잠금 아래에서 제출 가능 상태와 정원을 다시 확인한다. 원본 버전·검수 대기·파일 보존 요청·제출 이벤트를 같은 호출 트랜잭션에 기록한다. */
    public ContractJobSnapshot commit(Long userId, UUID jobId, Map<String, String> versionsBySourceId) {
        usageAllowanceManager.lockAccount(userId);
        Instant now = clock.instant();
        ContractJob jobEntity = jobRepository
                .findByJobPublicIdForUpdate(jobId)
                .filter(job -> job.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND));
        // 외부 객체 검증 중 다른 요청이 commit했을 수 있으므로 잠금 획득 후 재검증한다.
        if (jobEntity.getStatus() != ContractJobStatus.UPLOADING) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }

        List<ContractDocument> documents =
                documentRepository.findAllByUserIdAndJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(
                        userId, jobId);
        List<ContractSource> sources =
                sourceRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(jobId);
        contractAdmissionChecker.assertDocumentCapacity(documents.size());
        jobEntity.markProcessing(now, now.plus(PROCESSING_TTL));

        for (ContractSource source : sources) {
            source.commit(versionsBySourceId.get(source.getSourcePublicId().toString()));
        }

        Map<UUID, List<ContractSource>> sourcesByDocumentId =
                sources.stream().collect(Collectors.groupingBy(ContractSource::getDocumentPublicId));
        for (ContractDocument document : documents) {
            usageAllowanceManager.reserve(
                    userId,
                    UsageFeature.CONTRACT_REGISTRATION,
                    document.getDocumentPublicId().toString());
            document.awaitManualReview();
            List<ContractArtifactReference> sourceReferences =
                    sourcesByDocumentId.getOrDefault(document.getDocumentPublicId(), List.of()).stream()
                            .map(source -> new ContractArtifactReference(
                                    source.getObjectKey(), source.getObjectVersionId(), source.getChecksumSha256()))
                            .toList();
            contractStorageOutboxAppender.enqueueSourcePromotion(
                    jobId, document.getDocumentPublicId(), sourceReferences);
        }
        contractJobReconciler.reconcile(jobId);
        List<UUID> documentIds =
                documents.stream().map(ContractDocument::getDocumentPublicId).toList();
        ContractSubmittedEvent submittedEvent = new ContractSubmittedEvent(jobId, documentIds);
        eventPublisher.publishEvent(submittedEvent);

        return reader.loadOwnedJob(userId, jobId);
    }
}
