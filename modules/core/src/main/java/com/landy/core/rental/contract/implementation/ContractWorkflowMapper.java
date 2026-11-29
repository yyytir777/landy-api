package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentError;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractReviewState;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStage;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractFailureType;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/**
 * JPA entity 묶음을 앱 응답에 쓰는 snapshot 모델로 변환한다.
 */
@Component
public class ContractWorkflowMapper {

    private final Clock clock;

    public ContractWorkflowMapper(Clock clock) {
        this.clock = clock;
    }

    /** 이미 조회한 작업·문서·원본을 응답용 스냅샷으로 구성한다. 감사 시각과 UTC 업무 마커의 저장 기준을 구분해 변환한다. */
    public ContractJobSnapshot toJob(
            ContractJob job, List<ContractDocument> documents, Map<UUID, List<ContractSource>> sourcesByDocumentId) {
        ExternalContractJobStatus status = ContractTypeMapper.toContract(job.getStatus());
        List<ContractDocumentSnapshot> documentSnapshots = documents.stream()
                .map(document -> toDocument(
                        document, sourcesByDocumentId.getOrDefault(document.getDocumentPublicId(), List.of())))
                .toList();
        return new ContractJobSnapshot(
                job.getJobPublicId().toString(),
                job.getUserId(),
                job.getPropertyId(),
                status,
                documentSnapshots,
                instant(job.getCreatedAt()),
                instant(job.getUpdatedAt()),
                job.expiresAtInstant(),
                job.committedAtInstant(),
                job.completedAtInstant(),
                // 업무 marker는 audit timestamp와 달리 UTC 로컬값으로 저장한다.
                job.getResultNotifiedAt() == null
                        ? null
                        : job.getResultNotifiedAt().toInstant(ZoneOffset.UTC));
    }

    /** 문서 상태와 원본 순서를 스냅샷에 옮기며 오류나 보관 정보가 없으면 해당 값은 비워 둔다. */
    public ContractDocumentSnapshot toDocument(ContractDocument document, List<ContractSource> sources) {
        ExternalContractFailureType errorType = ContractTypeMapper.toContract(document.getErrorType());
        ContractDocumentError error = errorType == null
                ? null
                : new ContractDocumentError(errorType, Boolean.TRUE.equals(document.getErrorRetryable()));
        ExternalContractStoredDocumentStatus storedDocumentStatus =
                ContractTypeMapper.toContract(document.getStoredDocumentStatus());
        ContractReviewState reviewState = storedDocumentStatus == null
                ? null
                : new ContractReviewState(
                        storedDocumentStatus,
                        document.getTenantId(),
                        document.getDraftRevision(),
                        document.getWarningCount());
        ExternalContractAnalysisStatus analysisStatus = ContractTypeMapper.toContract(document.getAnalysisStatus());
        ExternalContractAnalysisStage analysisStage = ContractTypeMapper.toContract(document.getAnalysisStage());
        ExternalContractDecisionStatus decisionStatus = ContractTypeMapper.toContract(document.getDecisionStatus());
        List<ContractSourceSnapshot> sourceSnapshots =
                sources.stream().map(this::toSource).toList();
        return new ContractDocumentSnapshot(
                document.getDocumentPublicId().toString(),
                document.getDocumentIndex(),
                analysisStatus,
                analysisStage,
                decisionStatus,
                error,
                document.retryAvailableAtInstant(),
                reviewState,
                sourceSnapshots,
                instant(document.getCreatedAt()),
                instant(document.getUpdatedAt()));
    }

    /** 업로드와 파일 검증에 필요한 원본 메타데이터를 엔티티 밖에서 사용할 스냅샷으로 옮긴다. */
    public ContractSourceSnapshot toSource(ContractSource source) {
        ExternalContractSourceStatus status = ContractTypeMapper.toContract(source.getStatus());
        return new ContractSourceSnapshot(
                source.getSourcePublicId().toString(),
                source.getSourceIndex(),
                status,
                source.getContentType(),
                source.getContentLength(),
                source.getChecksumSha256(),
                source.getObjectKey(),
                source.getObjectVersionId());
    }

    /** JPA 감사 시각을 Clock의 시간대로 해석해 시점으로 변환하며 없는 시각은 그대로 유지한다. */
    private Instant instant(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.atZone(clock.getZone()).toInstant();
    }
}
