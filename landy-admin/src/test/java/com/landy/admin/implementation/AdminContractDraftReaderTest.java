package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.landy.admin.application.dto.AdminContractDocumentDraftResponse;
import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.global.exception.ContractDraftArtifactInvalidException;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

@ExtendWith(OutputCaptureExtension.class)
class AdminContractDraftReaderTest {

    private final AdminContractDocumentReader documentReader = mock(AdminContractDocumentReader.class);
    private final AdminContractStoredDraftReader storedDraftReader = mock(AdminContractStoredDraftReader.class);
    private final AdminContractDraftReader reader = new AdminContractDraftReader(documentReader, storedDraftReader);
    private final UUID documentId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final ContractOcrDocument document = AdminContractOcrEntityFixture.uploading(documentId, jobId, 7L, 11L);

    @Test
    void activeDraftPreservesValuesAndAuditsTheAdministratorWithoutLoggingPersonalData(CapturedOutput output) {
        ContractOcrDraftValues values = new ContractOcrDraftValues(
                "draft-private-name", "101", "010-1234-5678", 100L, 0L, 1000L, 5, null, null, null, null);
        when(documentReader.require(documentId)).thenReturn(document);
        when(storedDraftReader.readOwnedDraft(7L, jobId, documentId)).thenReturn(values);

        Optional<AdminContractDocumentDraftResponse> draft = reader.findDraft(99L, documentId);

        assertThat(draft).contains(AdminContractDocumentDraftResponse.of(documentId.toString(), values));
        assertThat(reader.getDraft(99L, documentId).values()).isSameAs(values);
        assertThat(output).contains("draft 열람: adminUserId=99, documentId=" + documentId);
        assertThat(output).doesNotContain("draft-private-name", "010-1234-5678");
    }

    @ParameterizedTest
    @EnumSource(
            value = ContractOcrErrorCode.class,
            names = {"CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND", "CONTRACT_OCR_DRAFT_NOT_AVAILABLE"})
    void onlyAnAbsentActiveDraftBecomesEmptyWhileLegacyKeepsItsError(ContractOcrErrorCode errorCode) {
        when(documentReader.require(documentId)).thenReturn(document);
        ContractOcrException unavailableDraft = ContractOcrException.of(errorCode);
        when(storedDraftReader.readOwnedDraft(7L, jobId, documentId)).thenThrow(unavailableDraft);

        assertThat(reader.findDraft(99L, documentId)).isEmpty();
        assertThatThrownBy(() -> reader.getDraft(99L, documentId)).isSameAs(unavailableDraft);
    }

    @Test
    void missingDocumentIsNotReportedAsAnEmptyDraft() {
        ContractOcrException missingDocument =
                ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        when(documentReader.require(documentId)).thenThrow(missingDocument);

        assertThatThrownBy(() -> reader.findDraft(99L, documentId)).isSameAs(missingDocument);
        verifyNoInteractions(storedDraftReader);
    }

    @Test
    void inspectionOwnershipFailuresRemainErrors() {
        when(documentReader.require(documentId)).thenReturn(document);
        ContractOcrException ownershipFailure =
                ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        when(storedDraftReader.readOwnedDraft(7L, jobId, documentId)).thenThrow(ownershipFailure);

        assertThatThrownBy(() -> reader.findDraft(99L, documentId)).isSameAs(ownershipFailure);
        verify(storedDraftReader).readOwnedDraft(7L, jobId, documentId);
    }

    @Test
    void storageFailuresAndCorruptedArtifactsRemainErrors() {
        when(documentReader.require(documentId)).thenReturn(document);
        ContractStorageUnavailableException storageFailure =
                new ContractStorageUnavailableException(Duration.ofSeconds(5), new IllegalStateException("offline"));
        ContractDraftArtifactInvalidException invalidArtifact =
                new ContractDraftArtifactInvalidException(ContractOcrFailureType.DRAFT_SCHEMA_INVALID);
        when(storedDraftReader.readOwnedDraft(7L, jobId, documentId))
                .thenThrow(storageFailure)
                .thenThrow(invalidArtifact);

        assertThatThrownBy(() -> reader.findDraft(99L, documentId)).isSameAs(storageFailure);
        assertThatThrownBy(() -> reader.findDraft(99L, documentId)).isSameAs(invalidArtifact);
    }
}
