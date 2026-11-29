package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStage;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;
import com.landy.core.rental.contract.domain.type.ContractSourceStatus;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.contract.implementation.ContractWorkflowMapper;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStage;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractFailureType;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/** 저장 엔티티를 API 계약으로 변환해도 상태 코드·누락값·시각의 의미가 달라지지 않는다. */
class ContractPublicResultMappingTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final LocalDateTime AUDIT_TIME = LocalDateTime.parse("2026-09-29T09:00:00");
    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final ContractWorkflowMapper workflowMapper =
            new ContractWorkflowMapper(Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));

    @Test
    void workflowConvertsPersistedStatusesWithoutChangingFailureAndTimeMetadata() {
        ContractJob job = mock(ContractJob.class);
        when(job.getJobPublicId()).thenReturn(UUID.randomUUID());
        when(job.getStatus()).thenReturn(ContractJobStatus.PROCESSING);
        when(job.getCreatedAt()).thenReturn(AUDIT_TIME);
        when(job.getResultNotifiedAt()).thenReturn(LocalDateTime.parse("2026-09-29T00:01:00"));
        ContractDocument document = mock(ContractDocument.class);
        when(document.getDocumentPublicId()).thenReturn(DOCUMENT_ID);
        when(document.getAnalysisStatus()).thenReturn(ContractAnalysisStatus.RETRYABLE_FAILED);
        when(document.getAnalysisStage()).thenReturn(ContractAnalysisStage.LLM);
        when(document.getDecisionStatus()).thenReturn(ContractDecisionStatus.PENDING);
        when(document.getErrorType()).thenReturn(ContractFailureType.OPENAI_RATE_LIMIT);
        when(document.getErrorRetryable()).thenReturn(true);
        when(document.getTenantId()).thenReturn(null);
        when(document.getStoredDocumentStatus()).thenReturn(ContractStoredDocumentStatus.ACTIVE);
        when(document.retryAvailableAtInstant()).thenReturn(NOW.plusSeconds(30));
        when(document.getCreatedAt()).thenReturn(AUDIT_TIME);
        ContractSource source = mock(ContractSource.class);
        when(source.getSourcePublicId()).thenReturn(UUID.randomUUID());
        when(source.getStatus()).thenReturn(ContractSourceStatus.COMMITTED);
        when(source.getObjectKey()).thenReturn("pinned-original");
        when(source.getObjectVersionId()).thenReturn("pinned-version");

        ContractJobSnapshot result = workflowMapper.toJob(job, List.of(document), Map.of(DOCUMENT_ID, List.of(source)));

        assertThat(result.status()).isEqualTo(ExternalContractJobStatus.PROCESSING);
        assertThat(result.createdAt()).isEqualTo(NOW);
        assertThat(result.updatedAt()).isNull();
        assertThat(result.decisionCompletedAt()).isEqualTo(NOW.plusSeconds(60));
        ContractDocumentSnapshot mappedDocument = result.documents().getFirst();
        assertThat(mappedDocument.analysisStatus()).isEqualTo(ExternalContractAnalysisStatus.RETRYABLE_FAILED);
        assertThat(mappedDocument.analysisStage()).isEqualTo(ExternalContractAnalysisStage.LLM);
        assertThat(mappedDocument.decisionStatus()).isEqualTo(ExternalContractDecisionStatus.PENDING);
        assertThat(mappedDocument.error().type()).isEqualTo(ExternalContractFailureType.OPENAI_RATE_LIMIT);
        assertThat(mappedDocument.error().retryable()).isTrue();
        assertThat(mappedDocument.retryAvailableAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(mappedDocument.reviewState().storedDocumentStatus())
                .isEqualTo(ExternalContractStoredDocumentStatus.ACTIVE);
        assertThat(mappedDocument.reviewState().linkedTenantId()).isNull();
        assertThat(mappedDocument.sources().getFirst().status()).isEqualTo(ExternalContractSourceStatus.COMMITTED);
        assertThat(mappedDocument.sources().getFirst().objectKey()).isEqualTo("pinned-original");
        assertThat(mappedDocument.sources().getFirst().objectVersionId()).isEqualTo("pinned-version");
    }

    @Test
    void missingErrorAndStoredDocumentRemainAbsent() {
        ContractDocument document = mock(ContractDocument.class);
        when(document.getDocumentPublicId()).thenReturn(DOCUMENT_ID);
        when(document.getAnalysisStatus()).thenReturn(ContractAnalysisStatus.UPLOADING);
        when(document.getDecisionStatus()).thenReturn(ContractDecisionStatus.PENDING);

        ContractDocumentSnapshot result = workflowMapper.toDocument(document, List.of());

        assertThat(result.analysisStatus()).isEqualTo(ExternalContractAnalysisStatus.UPLOADING);
        assertThat(result.analysisStage()).isNull();
        assertThat(result.error()).isNull();
        assertThat(result.reviewState()).isNull();
        assertThat(result.sources()).isEmpty();
    }
}
