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

import com.landy.admin.fixture.AdminContractOcrEntityFixture;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

/** 활성 보관 draft 판정과 소유 문서 draft 열람이 사용자 앱의 draft 조회와 같은 조건·오류를 쓰는지 확인한다. */
class AdminContractStoredDraftReaderTest {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();
    private static final UUID JOB_ID = UUID.randomUUID();

    private final ContractOcrDocumentRepository documents = mock(ContractOcrDocumentRepository.class);
    private final ContractOcrStoredDocumentRepository storedDocuments = mock(ContractOcrStoredDocumentRepository.class);
    private final ContractOcrDraftArtifactReader draftReader = mock(ContractOcrDraftArtifactReader.class);
    private final AdminContractStoredDraftReader reader =
            new AdminContractStoredDraftReader(documents, storedDocuments, draftReader);

    @Test
    void activeOwnedDraftReturnsItsPinnedReference() {
        ContractOcrStoredDocument stored = AdminContractOcrEntityFixture.activeStored(DOCUMENT_ID, 7L, "draft-key");
        when(storedDocuments.findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(DOCUMENT_ID, 7L))
                .thenReturn(Optional.of(stored));

        assertThat(reader.requireActiveDraft(7L, DOCUMENT_ID))
                .isEqualTo(new ContractOcrArtifactReference("draft-key", "draft-version", "draft-checksum"));
    }

    @Test
    void missingOrInactiveStoredDocumentKeepsTheUserPathErrors() {
        ContractOcrStoredDocument storing = AdminContractOcrEntityFixture.activeStored(DOCUMENT_ID, 7L, "draft-key");
        AdminContractOcrEntityFixture.set(storing, "status", ContractOcrStoredDocumentStatus.STORING);
        when(storedDocuments.findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(DOCUMENT_ID, 7L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(storing));

        assertThatThrownBy(() -> reader.requireActiveDraft(7L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND);
        assertThatThrownBy(() -> reader.requireActiveDraft(7L, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_NOT_AVAILABLE);
    }

    @Test
    void ownedDraftReadsTheActiveDraftValues() {
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .thenReturn(Optional.of(AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L)));
        ContractOcrStoredDocument stored = AdminContractOcrEntityFixture.activeStored(DOCUMENT_ID, 7L, "draft-key");
        when(storedDocuments.findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(DOCUMENT_ID, 7L))
                .thenReturn(Optional.of(stored));
        ContractOcrDraftValues values =
                new ContractOcrDraftValues("임차인", "101", "010-1234-5678", 1L, 0L, 0L, 5, null, null, null, null);
        when(draftReader.read(stored.draftReference())).thenReturn(new ContractOcrDraftArtifact(values, List.of()));

        assertThat(reader.readOwnedDraft(7L, JOB_ID, DOCUMENT_ID)).isSameAs(values);
    }

    @Test
    void documentOutsideTheOwnerOrUploadIsNotFoundBeforeReadingStorage() {
        when(documents.findByDocumentPublicIdAndDeletedAtIsNull(DOCUMENT_ID))
                .thenReturn(Optional.of(AdminContractOcrEntityFixture.reviewRequired(DOCUMENT_ID, JOB_ID, 7L, 11L)));

        assertThatThrownBy(() -> reader.readOwnedDraft(8L, JOB_ID, DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        assertThatThrownBy(() -> reader.readOwnedDraft(7L, UUID.randomUUID(), DOCUMENT_ID))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        verifyNoInteractions(storedDocuments, draftReader);
    }
}
