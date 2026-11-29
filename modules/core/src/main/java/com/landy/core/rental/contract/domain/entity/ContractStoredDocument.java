package com.landy.core.rental.contract.domain.entity;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;

/**
 * 관리자 검수 입력 또는 이전 OCR 결과 draft와 계약서 파일의 보관 상태를 추적한다.
 *
 * <p>보관 행 생성과 보존 대기(STORING) 저장은 관리자 검수와 배포 전에 시작한 worker 결과가 contract-ocr가 소유한 같은 테이블의
 * 별도 엔티티로 수행한다. 이 엔티티는 사용자 조회·draft 교체·삭제와 공용 보존 처리의 활성화를 담당한다.
 */
@Entity
@Table(name = "contract_stored_documents")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractStoredDocument extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_stored_document_id")
    private Long contractStoredDocumentId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Column(name = "s3_prefix", nullable = false, length = 1024)
    private String s3Prefix;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractStoredDocumentStatus status;

    @Column(name = "draft_key", length = 1024)
    private String draftKey;

    @Column(name = "draft_version_id", length = 1024)
    private String draftVersionId;

    @Column(name = "draft_checksum_sha256", length = 128)
    private String draftChecksumSha256;

    @Column(name = "draft_revision", nullable = false)
    private Integer draftRevision;

    @Column(name = "warning_count", nullable = false)
    private Integer warningCount;

    public void activate(ContractArtifactReference draft, int warnings) {
        if (warnings < 0 || warnings > 20) {
            throw new IllegalArgumentException("warning count는 0 이상 20 이하여야 합니다.");
        }
        if (status == ContractStoredDocumentStatus.DELETING) {
            throw new IllegalStateException("삭제 중인 보관 계약서는 활성화할 수 없습니다.");
        }
        if (status == ContractStoredDocumentStatus.ACTIVE) {
            if (!Objects.equals(draftKey, draft.key())
                    || !Objects.equals(draftVersionId, draft.versionId())
                    || !Objects.equals(draftChecksumSha256, draft.checksumSha256())
                    || !Objects.equals(warningCount, warnings)) {
                throw new IllegalStateException("이미 활성화된 보관 계약서의 draft를 변경할 수 없습니다.");
            }
            return;
        }
        this.draftKey = draft.key();
        this.draftVersionId = draft.versionId();
        this.draftChecksumSha256 = draft.checksumSha256();
        this.warningCount = warnings;
        this.status = ContractStoredDocumentStatus.ACTIVE;
    }

    public ContractArtifactReference draftReference() {
        if (draftKey == null || draftVersionId == null || draftChecksumSha256 == null) {
            return null;
        }
        return new ContractArtifactReference(draftKey, draftVersionId, draftChecksumSha256);
    }

    public boolean replaceDraft(
            int expectedRevision,
            ContractArtifactReference expectedDraft,
            int nextRevision,
            ContractArtifactReference nextDraft,
            int warnings) {
        if (status != ContractStoredDocumentStatus.ACTIVE) {
            throw new IllegalStateException("활성 상태의 보관 계약서만 draft를 변경할 수 있습니다.");
        }
        if (!Objects.equals(draftRevision, expectedRevision) || !Objects.equals(draftReference(), expectedDraft)) {
            return false;
        }
        if (nextRevision <= expectedRevision) {
            throw new IllegalArgumentException("새 draft revision은 현재 revision보다 커야 합니다.");
        }
        if (nextDraft == null) {
            throw new IllegalArgumentException("새 draft reference는 필수입니다.");
        }
        if (warnings < 0 || warnings > 20) {
            throw new IllegalArgumentException("warning count는 0 이상 20 이하여야 합니다.");
        }
        this.draftKey = nextDraft.key();
        this.draftVersionId = nextDraft.versionId();
        this.draftChecksumSha256 = nextDraft.checksumSha256();
        this.draftRevision = nextRevision;
        this.warningCount = warnings;
        return true;
    }

    public void beginDeletion() {
        if (isDeleted()) {
            return;
        }
        if (status == ContractStoredDocumentStatus.STORING) {
            throw new IllegalStateException("저장 중인 계약서는 삭제할 수 없습니다.");
        }
        this.status = ContractStoredDocumentStatus.DELETING;
    }

    /** 검수 거절·탈퇴는 저장 중인 원본도 제거한다. 호출자는 대기 중인 승격 작업을 함께 취소한다. */
    public void beginDeletionAfterDecision() {
        if (!isDeleted()) {
            status = ContractStoredDocumentStatus.DELETING;
        }
    }

    public void completeDeletion(LocalDateTime now) {
        if (isDeleted()) {
            return;
        }
        if (status != ContractStoredDocumentStatus.DELETING) {
            throw new IllegalStateException("삭제 처리 중인 계약서만 삭제 완료할 수 있습니다.");
        }
        markDeleted(now);
    }
}
