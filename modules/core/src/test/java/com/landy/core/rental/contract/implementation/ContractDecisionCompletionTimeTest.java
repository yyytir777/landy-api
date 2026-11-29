package com.landy.core.rental.contract.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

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
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

class ContractDecisionCompletionTimeTest {
    private static final UUID UPLOAD_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");

    @Test
    void decisionCompletionTimeRemainsFixedWhenStoredFilesAndDocumentChange() {
        Instant decisionAt = NOW.plusSeconds(90);
        ZoneId zone = ZoneId.of("Asia/Seoul");
        ContractWorkflowMapper mapper = new ContractWorkflowMapper(Clock.fixed(decisionAt, zone));
        ContractJob job = ContractJob.create(UPLOAD_ID, 1L, 11L, NOW, NOW.plusSeconds(300));
        job.markProcessing(NOW, NOW.plusSeconds(300));
        job.markCompleted(NOW, NOW.plusSeconds(300));
        job.markResultNotified(decisionAt);
        ContractDocument document = mock(ContractDocument.class);
        given(document.getDocumentPublicId()).willReturn(DOCUMENT_ID);
        given(document.getAnalysisStatus()).willReturn(ContractAnalysisStatus.REVIEW_REQUIRED);
        given(document.getDecisionStatus()).willReturn(ContractDecisionStatus.REGISTERED);
        given(document.getTenantId()).willReturn(91L);
        given(document.getStoredDocumentStatus()).willReturn(ContractStoredDocumentStatus.STORING);
        given(document.getUpdatedAt()).willReturn(LocalDateTime.ofInstant(decisionAt, zone));
        ContractJobSnapshot beforePromotion = mapper.toJob(job, List.of(document), Map.of());
        given(document.getStoredDocumentStatus()).willReturn(ContractStoredDocumentStatus.ACTIVE);
        given(document.getUpdatedAt()).willReturn(LocalDateTime.ofInstant(decisionAt.plusSeconds(600), zone));
        ContractJobSnapshot afterPromotionAndUpdate = mapper.toJob(job, List.of(document), Map.of());
        assertThat(afterPromotionAndUpdate.documents().getFirst().updatedAt())
                .isAfter(beforePromotion.documents().getFirst().updatedAt());
        assertThat(afterPromotionAndUpdate.decisionCompletedAt()).isEqualTo(decisionAt);
    }
}
