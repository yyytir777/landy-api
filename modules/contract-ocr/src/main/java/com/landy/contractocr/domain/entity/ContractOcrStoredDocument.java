package com.landy.contractocr.domain.entity;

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

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * 관리자 검수 입력 또는 이전 OCR 결과 draft와 계약서 파일의 보관 상태다. 사용자 조회·draft 교체·삭제 요청은 사용자 경로(core)가
 * 같은 테이블의 별도 엔티티로 수행하고, 이 엔티티는 관리자 검수·이전 worker 결과의 보관 행 생성과 보존 대기(STORING) 저장,
 * 공용 보존 처리의 활성화·삭제 시작·삭제 완료를 소유한다.
 *
 * <p>core 보관 엔티티에는 버전 컬럼이 없으므로 사용자 draft 교체·삭제와의 직렬화는 같은 행의 PESSIMISTIC_WRITE 잠금에 맡긴다.
 * 같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 함께 만들므로 공통 컬럼 정의는 core와 같게 둔다.
 */
@Entity(name = "ContractOcrStoredDocument")
@Table(name = "contract_stored_documents")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrStoredDocument extends ContractOcrBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_stored_document_id")
    private Long contractStoredDocumentId;

    @Column(name = "document_public_id", nullable = false, updatable = false)
    private UUID documentPublicId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Column(name = "s3_prefix", nullable = false, length = 1024, updatable = false)
    private String s3Prefix;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractOcrStoredDocumentStatus status;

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

    /** 처음 보존하는 문서의 보관 행을 STORING·revision 0·경고 0으로 만든다. */
    public static ContractOcrStoredDocument storing(
            UUID documentPublicId, Long userId, Long propertyId, String s3Prefix) {
        ContractOcrStoredDocument document = new ContractOcrStoredDocument();
        document.documentPublicId = documentPublicId;
        document.userId = userId;
        document.propertyId = propertyId;
        document.s3Prefix = s3Prefix;
        document.status = ContractOcrStoredDocumentStatus.STORING;
        document.draftRevision = 0;
        document.warningCount = 0;
        return document;
    }

    /** 기존 보관 행을 재사용할 때 소유자·건물·S3 prefix가 같은지 확인해 다른 문서의 파일과 섞이지 않게 한다. */
    public void validateIdentity(Long expectedUserId, Long expectedPropertyId, String expectedS3Prefix) {
        if (!Objects.equals(userId, expectedUserId)
                || !Objects.equals(propertyId, expectedPropertyId)
                || !Objects.equals(s3Prefix, expectedS3Prefix)) {
            throw new IllegalStateException("보관 계약서의 소유자 또는 S3 prefix가 일치하지 않습니다.");
        }
    }

    /** 문서 잠금과 등록 트랜잭션 안에서 보관 목록의 건물을 실제 등록 건물에 연결한다. 파일·소유자 identity는 유지한다. */
    public void assignRegisteredProperty(Long registeredPropertyId) {
        if (registeredPropertyId == null || registeredPropertyId <= 0) {
            throw new IllegalArgumentException("등록 건물 ID는 양수여야 합니다.");
        }
        if (status == ContractOcrStoredDocumentStatus.DELETING || isDeleted()) {
            throw new IllegalStateException("삭제 중인 계약서의 건물을 변경할 수 없습니다.");
        }
        this.propertyId = registeredPropertyId;
    }

    /** 관리자가 확정한 값은 먼저 저장하고, 원본·draft의 보존 태그가 적용될 때 공용 보존 처리가 ACTIVE로 바꾼다. */
    public void stageManualDraft(ContractOcrArtifactReference draft, int revision) {
        if (status == ContractOcrStoredDocumentStatus.DELETING || isDeleted()) {
            throw new IllegalStateException("삭제 중인 계약서에는 검수 결과를 저장할 수 없습니다.");
        }
        this.draftKey = draft.key();
        this.draftVersionId = draft.versionId();
        this.draftChecksumSha256 = draft.checksumSha256();
        this.draftRevision = revision;
        this.warningCount = 0;
        this.status = ContractOcrStoredDocumentStatus.STORING;
    }

    /** core {@code ContractStoredDocument#activate}와 같은 규칙으로 보존을 마친 draft를 활성 보관본으로 연결한다. */
    public void activate(ContractOcrArtifactReference draft, int warnings) {
        if (warnings < 0 || warnings > 20) {
            throw new IllegalArgumentException("warning count는 0 이상 20 이하여야 합니다.");
        }
        if (status == ContractOcrStoredDocumentStatus.DELETING) {
            throw new IllegalStateException("삭제 중인 보관 계약서는 활성화할 수 없습니다.");
        }
        if (status == ContractOcrStoredDocumentStatus.ACTIVE) {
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
        this.status = ContractOcrStoredDocumentStatus.ACTIVE;
    }

    /** 세 값이 모두 있을 때만 현재 draft 참조를 돌려준다. */
    public ContractOcrArtifactReference draftReference() {
        if (draftKey == null || draftVersionId == null || draftChecksumSha256 == null) {
            return null;
        }
        return new ContractOcrArtifactReference(draftKey, draftVersionId, draftChecksumSha256);
    }

    /** 반려된 등록용 초안은 보관 목록에서 숨긴다. 원본 파일과 workflow 행은 관리자 열람용으로 유지한다. */
    public void retireAfterRejection(LocalDateTime now) {
        if (!isDeleted() && status != ContractOcrStoredDocumentStatus.DELETING) {
            markDeleted(now);
        }
    }

    /** 명시적 문서 삭제·탈퇴는 저장 중인 원본도 제거한다. 호출자는 대기 중인 승격 작업을 함께 취소한다. */
    public void beginDeletionAfterDecision() {
        if (!isDeleted()) {
            status = ContractOcrStoredDocumentStatus.DELETING;
        }
    }

    /** 문서 경로 삭제가 끝난 보관 행을 삭제 표시한다. 이미 삭제된 행은 그대로 둔다. */
    public void completeDeletion(LocalDateTime now) {
        if (isDeleted()) {
            return;
        }
        if (status != ContractOcrStoredDocumentStatus.DELETING) {
            throw new IllegalStateException("삭제 처리 중인 계약서만 삭제 완료할 수 있습니다.");
        }
        markDeleted(now);
    }
}
