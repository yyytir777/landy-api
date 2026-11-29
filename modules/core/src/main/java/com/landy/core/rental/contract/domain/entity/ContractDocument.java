package com.landy.core.rental.contract.domain.entity;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.ColumnDefault;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStage;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractAttemptStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;

/**
 * job 안의 계약서 1건을 나타내는 JPA entity다. 분석 상태와 사용자 결정 상태를 가진다.
 *
 * <p>관리자 검수의 draft 확정·반려 전이와 반려 사유({@code rejection_reason}), 배포 전에 시작한 worker 실행의 선점·보존·실패
 * 전이는 contract-ocr가 소유한 같은 테이블의 별도 엔티티가 기록한다(관리자 검수도 그 엔티티를 쓴다). 이 엔티티는 사용자 흐름과
 * 공용 저장 처리에 필요한 컬럼과 전이만 가진다.
 */
@Entity
@Table(name = "contract_documents")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractDocument extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_document_id")
    private Long contractDocumentId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "job_public_id", nullable = false)
    private UUID jobPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Column(name = "document_index", nullable = false)
    private Integer documentIndex;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_status", nullable = false)
    private ContractAnalysisStatus analysisStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_stage")
    private ContractAnalysisStage analysisStage;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_status", nullable = false)
    private ContractDecisionStatus decisionStatus;

    // 이전 worker 실행 컬럼은 검수 대기 전이에서 비우기만 한다. 늦게 도착한 이전 callback이 현재 실행 불일치로
    // 무시되게 하는 fence이며, 값의 기록과 해석은 contract-ocr의 이전 실행 경로가 소유한다.
    @Getter(AccessLevel.NONE)
    @Column(name = "current_attempt_public_id")
    private UUID currentAttemptPublicId;

    @Getter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @Column(name = "current_attempt_status")
    private ContractAttemptStatus currentAttemptStatus;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "retry_available_at")
    private LocalDateTime retryAvailableAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_type")
    private ContractFailureType errorType;

    @Column(name = "error_retryable")
    private Boolean errorRetryable;

    // 관리자 반려가 기록한 정책을 결과 회수에서만 읽는다. 사용자 결정은 이 값을 바꾸지 않는다.
    @ColumnDefault("false")
    @Column(name = "result_notification_suppressed", nullable = false, insertable = false, updatable = false)
    private boolean resultNotificationSuppressed;

    // 관리자 결정이 저장한 사용자 안내문을 결과 회수에서도 그대로 사용한다. 사용자 경로는 쓰지 않는다.
    @Column(name = "rejection_notification_message", length = 255, insertable = false, updatable = false)
    private String rejectionNotificationMessage;

    // 선택 OCR 실행 여부는 contract-ocr가 기록한다. 일반 문서 삭제는 이 표식을 확인해 분석 테이블 접근을 생략한다.
    @ColumnDefault("false")
    @Column(name = "ocr_analysis_requested", nullable = false, insertable = false, updatable = false)
    private boolean ocrAnalysisRequested;

    @Enumerated(EnumType.STRING)
    @Column(name = "stored_document_status")
    private ContractStoredDocumentStatus storedDocumentStatus;

    @Column(name = "draft_revision", nullable = false)
    private Integer draftRevision;

    @Column(name = "warning_count", nullable = false)
    private Integer warningCount;

    @Version
    @Column(name = "row_version", nullable = false)
    private Long rowVersion;

    public static ContractDocument create(
            UUID documentId, UUID jobId, Long userId, Long propertyId, int documentIndex) {
        ContractDocument document = new ContractDocument();
        document.documentPublicId = documentId;
        document.jobPublicId = jobId;
        document.userId = userId;
        document.propertyId = propertyId;
        document.documentIndex = documentIndex;
        document.analysisStatus = ContractAnalysisStatus.UPLOADING;
        document.analysisStage = null;
        document.decisionStatus = ContractDecisionStatus.PENDING;
        document.draftRevision = 0;
        document.warningCount = 0;
        document.rowVersion = 0L;
        return document;
    }

    /** OCR 실행 이력과 독립적인 검수 대기다. 옛 callback은 current attempt 불일치로 무시된다. */
    public void awaitManualReview() {
        if (decisionStatus != ContractDecisionStatus.PENDING) {
            throw new IllegalStateException("결정이 끝난 계약서는 검수 대기로 되돌릴 수 없습니다.");
        }
        analysisStatus = ContractAnalysisStatus.REVIEW_REQUIRED;
        analysisStage = null;
        currentAttemptPublicId = null;
        currentAttemptStatus = null;
        errorType = null;
        errorRetryable = null;
        retryAvailableAt = null;
    }

    public void markStoredActive() {
        storedDocumentStatus = ContractStoredDocumentStatus.ACTIVE;
    }

    public void updateDraftMetadata(int draftRevision, int warningCount) {
        if (draftRevision < 0 || warningCount < 0) {
            throw new IllegalArgumentException("draft revision과 warning count는 0 이상이어야 합니다.");
        }
        this.draftRevision = draftRevision;
        this.warningCount = warningCount;
    }

    public void markRegistered(Long tenantId) {
        if (analysisStatus != ContractAnalysisStatus.REVIEW_REQUIRED
                || decisionStatus != ContractDecisionStatus.PENDING
                || this.tenantId != null) {
            throw new IllegalStateException("검토 대기 중인 계약서만 임차인 등록할 수 있습니다.");
        }
        this.decisionStatus = ContractDecisionStatus.REGISTERED;
        this.tenantId = tenantId;
    }

    public void markDiscarded() {
        if (decisionStatus == ContractDecisionStatus.DISCARDED) {
            return;
        }
        if (decisionStatus != ContractDecisionStatus.PENDING
                || tenantId != null
                || (analysisStatus != ContractAnalysisStatus.REVIEW_REQUIRED
                        && analysisStatus != ContractAnalysisStatus.RETRYABLE_FAILED
                        && analysisStatus != ContractAnalysisStatus.FINAL_FAILED)) {
            throw new IllegalStateException("분석이 끝나고 결정되지 않은 계약서만 제외할 수 있습니다.");
        }
        this.decisionStatus = ContractDecisionStatus.DISCARDED;
    }

    public boolean isRetryableAt(Instant now) {
        return decisionStatus == ContractDecisionStatus.PENDING
                && analysisStatus == ContractAnalysisStatus.RETRYABLE_FAILED
                && retryAvailableAtInstant() != null
                && !retryAvailableAtInstant().isAfter(now);
    }

    public boolean isAnalysisTerminal() {
        return analysisStatus == ContractAnalysisStatus.REVIEW_REQUIRED
                || analysisStatus == ContractAnalysisStatus.RETRYABLE_FAILED
                || analysisStatus == ContractAnalysisStatus.FINAL_FAILED;
    }

    public void clearStoredDocument() {
        this.storedDocumentStatus = null;
    }

    public Instant retryAvailableAtInstant() {
        return retryAvailableAt == null ? null : retryAvailableAt.toInstant(ZoneOffset.UTC);
    }
}
