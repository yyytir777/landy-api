package com.landy.contractocr.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;

/** 보관 행의 준비·관리자 확정·활성화·삭제 전이를 확인한다. */
class ContractOcrStoredDocumentTest {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();
    private static final ContractOcrArtifactReference DRAFT = new ContractOcrArtifactReference("draft", "v1", "sha");
    private static final ContractOcrArtifactReference OTHER = new ContractOcrArtifactReference("draft", "v2", "sha2");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 1, 9, 0);

    @Test
    @DisplayName("새 보관 행은 STORING·revision 0·경고 0이고 소유자·건물·경로가 다르면 재사용하지 않는다")
    void newRowAndIdentityCheck() {
        ContractOcrStoredDocument stored = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "prefix");

        assertThat(stored.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.STORING);
        assertThat(stored.getDraftRevision()).isZero();
        assertThat(stored.getWarningCount()).isZero();
        assertThat(stored.draftReference()).isNull();
        stored.validateIdentity(7L, 11L, "prefix");
        assertThatThrownBy(() -> stored.validateIdentity(8L, 11L, "prefix")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> stored.validateIdentity(7L, 12L, "prefix")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> stored.validateIdentity(7L, 11L, "other")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("등록 건물 재연결은 사용자 보관 목록의 건물만 바꾸고 파일과 소유자는 유지한다")
    void registeredPropertyAssignmentPreservesOwnerAndFiles() {
        ContractOcrStoredDocument stored = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "prefix");
        stored.stageManualDraft(DRAFT, 1);
        stored.assignRegisteredProperty(12L);
        stored.activate(DRAFT, 0);
        assertThat(stored.getPropertyId()).isEqualTo(12L);
        assertThat(stored.getUserId()).isEqualTo(7L);
        assertThat(stored.getS3Prefix()).isEqualTo("prefix");
        assertThat(stored.draftReference()).isEqualTo(DRAFT);
        assertThatThrownBy(() -> stored.assignRegisteredProperty(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> stored.assignRegisteredProperty(0L)).isInstanceOf(IllegalArgumentException.class);
        stored.beginDeletionAfterDecision();
        assertThatThrownBy(() -> stored.assignRegisteredProperty(13L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("관리자 확정 draft는 활성 보관본도 다시 보존 대기로 돌리고 삭제 중이면 거절한다")
    void stageManualDraft() {
        ContractOcrStoredDocument stored = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "prefix");
        stored.activate(DRAFT, 2);

        stored.stageManualDraft(OTHER, 3);

        assertThat(stored.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.STORING);
        assertThat(stored.draftReference()).isEqualTo(OTHER);
        assertThat(stored.getDraftRevision()).isEqualTo(3);
        assertThat(stored.getWarningCount()).isZero();
        stored.beginDeletionAfterDecision();
        assertThatThrownBy(() -> stored.stageManualDraft(DRAFT, 4)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("삭제 표시된 보관 행에는 상태와 무관하게 검수 결과를 저장하지 않는다")
    void stageManualDraftRejectsDeletedRow() {
        ContractOcrStoredDocument deleted = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "prefix");
        ReflectionTestUtils.setField(deleted, "deletedAt", NOW);

        assertThatThrownBy(() -> deleted.stageManualDraft(DRAFT, 1)).isInstanceOf(IllegalStateException.class);
        assertThat(deleted.getDraftKey()).isNull();
        assertThat(deleted.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.STORING);
    }

    @Test
    @DisplayName("같은 draft로 다시 활성화하면 그대로 두고 다른 draft·경고 수나 삭제 중이면 거절한다")
    void activation() {
        ContractOcrStoredDocument stored = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "prefix");

        stored.activate(DRAFT, 1);
        stored.activate(DRAFT, 1);

        assertThat(stored.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.ACTIVE);
        assertThat(stored.getDraftKey()).isEqualTo("draft");
        assertThat(stored.getWarningCount()).isOne();
        assertThatThrownBy(() -> stored.activate(OTHER, 1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> stored.activate(DRAFT, 21)).isInstanceOf(IllegalArgumentException.class);
        stored.beginDeletionAfterDecision();
        assertThatThrownBy(() -> stored.activate(DRAFT, 1)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("삭제 시작은 저장 중인 행도 삭제 중으로 바꾸고, 삭제 완료는 삭제 중인 행만 한 번 삭제 표시한다")
    void deletion() {
        ContractOcrStoredDocument storing = ContractOcrStoredDocument.storing(DOCUMENT_ID, 7L, 11L, "prefix");
        assertThatThrownBy(() -> storing.completeDeletion(NOW)).isInstanceOf(IllegalStateException.class);

        storing.beginDeletionAfterDecision();
        storing.completeDeletion(NOW);
        storing.completeDeletion(NOW.plusDays(1));

        assertThat(storing.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.DELETING);
        assertThat(storing.getDeletedAt()).isEqualTo(NOW);
        ReflectionTestUtils.setField(storing, "status", ContractOcrStoredDocumentStatus.ACTIVE);
        storing.beginDeletionAfterDecision();
        assertThat(storing.getStatus()).isEqualTo(ContractOcrStoredDocumentStatus.ACTIVE);
    }
}
