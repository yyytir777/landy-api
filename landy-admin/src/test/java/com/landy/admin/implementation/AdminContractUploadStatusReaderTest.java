package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.admin.infra.persistence.AdminContractOcrDocumentQueryRepository;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrJobStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/** 결정 뒤 업로드 상태가 사용자 앱 업로드 조회와 같은 범위·판정으로 계산되는지 확인한다. */
class AdminContractUploadStatusReaderTest {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();

    private final ContractOcrDocumentRepository documents = mock(ContractOcrDocumentRepository.class);
    private final ContractOcrJobRepository jobs = mock(ContractOcrJobRepository.class);
    private final AdminContractUploadStatusReader reader = new AdminContractUploadStatusReader(
            new AdminContractDocumentReader(documents, mock(AdminContractOcrDocumentQueryRepository.class)),
            jobs,
            documents);

    @Test
    void uploadIsCompletedOnlyWhenEveryDocumentIsDecided() {
        givenDocumentAndJob();
        ContractOcrDocument registered = decided(ContractOcrDecisionStatus.REGISTERED);
        ContractOcrDocument discarded = decided(ContractOcrDecisionStatus.DISCARDED);
        ContractOcrDocument pending = decided(ContractOcrDecisionStatus.PENDING);
        when(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(JOB_ID))
                .thenReturn(List.of(registered, discarded))
                .thenReturn(List.of(registered, pending))
                .thenReturn(List.of());

        assertThat(reader.read(DOCUMENT_ID)).isEqualTo("COMPLETED");
        assertThat(reader.read(DOCUMENT_ID)).isEqualTo("SUBMITTED");
        // 남은 문서가 없으면 결정할 문서도 없으므로 완료다.
        assertThat(reader.read(DOCUMENT_ID)).isEqualTo("COMPLETED");
    }

    @Test
    void missingOwnedUploadIsJobNotFound() {
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .thenReturn(Optional.of(AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L)));
        when(jobs.findByJobPublicIdAndUserIdAndDeletedAtIsNull(JOB_ID, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> reader.read(DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
    }

    @Test
    void silentRejectedDocumentWithoutUploadStillReportsTheRemainingDecisions() {
        ContractOcrDocument discarded = AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L);
        discarded.rejectManually("EXPIRED", false);
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID)).thenReturn(Optional.of(discarded));
        when(jobs.findByJobPublicIdAndUserIdAndDeletedAtIsNull(JOB_ID, 7L)).thenReturn(Optional.empty());
        when(documents.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(JOB_ID))
                .thenReturn(List.of(discarded))
                .thenReturn(List.of(discarded, decided(ContractOcrDecisionStatus.PENDING)));

        assertThat(reader.read(DOCUMENT_ID)).isEqualTo("COMPLETED");
        assertThat(reader.read(DOCUMENT_ID)).isEqualTo("SUBMITTED");
    }

    @ParameterizedTest
    @EnumSource(
            value = ContractOcrDecisionStatus.class,
            names = {"REGISTERED", "DISCARDED"})
    void missingUploadIsNotIgnoredForRegisteredOrNotifyingRejectedDocuments(ContractOcrDecisionStatus decision) {
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .thenReturn(
                        Optional.of(AdminContractOcrEntityFixture.decided(DOCUMENT_ID, JOB_ID, 7L, decision, null)));
        when(jobs.findByJobPublicIdAndUserIdAndDeletedAtIsNull(JOB_ID, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> reader.read(DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
    }

    @Test
    void missingDocumentIsDocumentNotFound() {
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> reader.read(DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        verifyNoInteractions(jobs);
    }

    private void givenDocumentAndJob() {
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .thenReturn(Optional.of(AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L)));
        when(jobs.findByJobPublicIdAndUserIdAndDeletedAtIsNull(JOB_ID, 7L))
                .thenReturn(Optional.of(AdminContractOcrEntityFixture.job(JOB_ID, 7L, ContractOcrJobStatus.COMPLETED)));
    }

    private ContractOcrDocument decided(ContractOcrDecisionStatus decision) {
        return AdminContractOcrEntityFixture.decided(UUID.randomUUID(), JOB_ID, 7L, decision, null);
    }
}
