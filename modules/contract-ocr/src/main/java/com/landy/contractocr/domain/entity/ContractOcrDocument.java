package com.landy.contractocr.domain.entity;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrAnalysisStage;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.global.entity.ContractOcrAuditable;
import com.landy.contractocr.global.entity.ContractOcrAuditingEntityListener;

/**
 * 관리자 검수와 contract-ocr 처리가 보는 contract_documents 행이다. 문서 생성·제출·사용자 결정은 사용자 경로(core)가
 * 같은 테이블의 별도 엔티티로 수행하고, 이 엔티티는 관리자 검수 결정(draft 확정·반려·임차인 등록), 재시도의 검수 대기 전이,
 * 배포 전에 시작한 worker 실행의 선점·보존·실패 전이와 공용 보존 처리의 보관 상태 전이를 소유한다.
 *
 * <p>행을 만들지 않으며 식별·소유 컬럼은 읽기 전용이다. 같은 행을 매핑하는 엔티티들과 {@code row_version}을 낙관적 잠금으로
 * 공유하고, 상태를 바꾸는 경로는 같은 행을 PESSIMISTIC_WRITE로 잠가 사용자 결정·재시도·탈퇴와 직렬화한다.
 *
 * <p>같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마(create-drop)를 함께 만들고 운영은 스키마를 검증만 하므로 공통 컬럼
 * 정의는 core와 같게 둔다. 시각 의미도 core와 같다: 재시도 가능 시각은 UTC 벽시계, 감사 시각은 contract-ocr Clock(KST)이다.
 */
@Entity(name = "ContractOcrDocument")
@Table(name = "contract_documents")
@EntityListeners(ContractOcrAuditingEntityListener.class)
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrDocument implements ContractOcrAuditable {

    // 행은 사용자 경로만 만든다. 생성 전략은 스키마 생성 시 core와 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_document_id")
    private Long contractDocumentId;

    @Column(name = "document_public_id", nullable = false, insertable = false, updatable = false)
    private UUID documentPublicId;

    @Column(name = "job_public_id", nullable = false, insertable = false, updatable = false)
    private UUID jobPublicId;

    @Column(name = "user_id", nullable = false, insertable = false, updatable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false, insertable = false, updatable = false)
    private Long propertyId;

    @Column(name = "document_index", nullable = false, insertable = false, updatable = false)
    private Integer documentIndex;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_status", nullable = false, insertable = false)
    private ContractOcrAnalysisStatus analysisStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_stage", insertable = false)
    private ContractOcrAnalysisStage analysisStage;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision_status", nullable = false, insertable = false)
    private ContractOcrDecisionStatus decisionStatus;

    @Column(name = "current_attempt_public_id", insertable = false)
    private UUID currentAttemptPublicId;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_attempt_status", insertable = false)
    private ContractOcrAttemptStatus currentAttemptStatus;

    @Column(name = "tenant_id", insertable = false)
    private Long tenantId;

    @Column(name = "retry_available_at", insertable = false)
    private LocalDateTime retryAvailableAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_type", insertable = false)
    private ContractOcrFailureType errorType;

    @Column(name = "error_retryable", insertable = false)
    private Boolean errorRetryable;

    @Column(name = "rejection_reason", length = 100, insertable = false)
    private String rejectionReason;

    @Column(name = "rejection_notification_message", length = 255, insertable = false)
    private String rejectionNotificationMessage;

    @ColumnDefault("false")
    @Column(name = "result_notification_suppressed", nullable = false, insertable = false)
    private boolean resultNotificationSuppressed;

    @ColumnDefault("false")
    @Column(name = "ocr_analysis_requested", nullable = false, insertable = false)
    private boolean ocrAnalysisRequested;

    @Enumerated(EnumType.STRING)
    @Column(name = "stored_document_status", insertable = false)
    private ContractOcrStoredDocumentStatus storedDocumentStatus;

    @Column(name = "draft_revision", nullable = false, insertable = false)
    private Integer draftRevision;

    @Column(name = "warning_count", nullable = false, insertable = false)
    private Integer warningCount;

    @Version
    @Column(name = "row_version", nullable = false)
    private Long rowVersion;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private LocalDateTime createdAt;

    // 관리자 결정과 이전 실행의 전이도 사용자 경로의 변경과 같이 갱신 시각을 바꿔 목록의 최근 변경 순서를 유지한다.
    @Column(name = "updated_at", nullable = false, insertable = false)
    private LocalDateTime updatedAt;

    // 문서 삭제는 사용자 경로와 탈퇴 정리만 기록한다.
    @Column(name = "deleted_at", insertable = false, updatable = false)
    private LocalDateTime deletedAt;

    /** 생성 시각은 행을 만드는 사용자 경로만 기록한다. 이 매핑은 갱신 시각만 core 감사와 같이 바꾼다. */
    @Override
    public void auditPersist(LocalDateTime now) {
        updatedAt = now;
    }

    @Override
    public void auditUpdate(LocalDateTime now) {
        updatedAt = now;
    }

    /** 선택 분석 이력을 남긴 문서는 결정·삭제 이후에도 분석 개인정보 정리 대상임을 유지한다. */
    public void markOcrAnalysisRequested() {
        ocrAnalysisRequested = true;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /**
     * core {@code ContractDocument#awaitManualReview()}와 같은 검수 대기 전이다. OCR 실행 이력과 독립적인 검수 대기이며 옛
     * callback은 현재 실행 불일치로 무시된다. 재시도가 쓰므로 반려 사유는 바꾸지 않는다.
     */
    public void awaitManualReview() {
        if (decisionStatus != ContractOcrDecisionStatus.PENDING) {
            throw new IllegalStateException("결정이 끝난 계약서는 검수 대기로 되돌릴 수 없습니다.");
        }
        analysisStatus = ContractOcrAnalysisStatus.REVIEW_REQUIRED;
        analysisStage = null;
        currentAttemptPublicId = null;
        currentAttemptStatus = null;
        errorType = null;
        errorRetryable = null;
        retryAvailableAt = null;
    }

    /** 관리자가 확정한 값을 새 draft revision으로 보존 대기에 올린다. 이전 OCR attempt는 현재 실행 불일치로 무시된다. */
    public void stageManualDraft(int revision) {
        awaitManualReviewWithoutRejection();
        draftRevision = revision;
        warningCount = 0;
        storedDocumentStatus = ContractOcrStoredDocumentStatus.STORING;
    }

    /** 원본 부적합으로 종결하고 첫 반려 사유와 알림 정책을 남긴다. 이미 반려된 문서는 재요청으로 바꾸지 않는다. */
    public void rejectManually(String reason, boolean notifyUser) {
        rejectManually(reason, notifyUser, null);
    }

    /** 사용자에게 보낼 문구도 첫 반려 때 고정해 묶음의 후속 결정·복구에서 같은 결과를 만든다. */
    public void rejectManually(String reason, boolean notifyUser, String notificationMessage) {
        if (decisionStatus == ContractOcrDecisionStatus.DISCARDED) {
            return;
        }
        if (analysisStatus == ContractOcrAnalysisStatus.UPLOADING) {
            throw new IllegalStateException("제출되지 않은 계약서는 거절할 수 없습니다.");
        }
        awaitManualReviewWithoutRejection();
        analysisStatus = ContractOcrAnalysisStatus.FINAL_FAILED;
        errorType = ContractOcrFailureType.SOURCE_INVALID;
        errorRetryable = false;
        rejectionReason = reason;
        resultNotificationSuppressed = !notifyUser;
        rejectionNotificationMessage = notifyUser && notificationMessage != null && !notificationMessage.isBlank()
                ? notificationMessage.strip()
                : null;
        markDiscarded();
    }

    /** core {@code ContractDocument#markRegistered}와 같은 규칙으로 검수 대기 문서를 등록된 임차인과 연결한다. */
    public void markRegistered(Long tenantId) {
        if (analysisStatus != ContractOcrAnalysisStatus.REVIEW_REQUIRED
                || decisionStatus != ContractOcrDecisionStatus.PENDING
                || this.tenantId != null) {
            throw new IllegalStateException("검토 대기 중인 계약서만 임차인 등록할 수 있습니다.");
        }
        this.decisionStatus = ContractOcrDecisionStatus.REGISTERED;
        this.tenantId = tenantId;
    }

    /** core {@code ContractDocument#markDiscarded()}와 같은 제외 조건이다. 재시도할 수 없는 실패와 반려를 최종 제외로 닫는다. */
    public void markDiscarded() {
        if (decisionStatus == ContractOcrDecisionStatus.DISCARDED) {
            return;
        }
        if (decisionStatus != ContractOcrDecisionStatus.PENDING
                || tenantId != null
                || (analysisStatus != ContractOcrAnalysisStatus.REVIEW_REQUIRED
                        && analysisStatus != ContractOcrAnalysisStatus.RETRYABLE_FAILED
                        && analysisStatus != ContractOcrAnalysisStatus.FINAL_FAILED)) {
            throw new IllegalStateException("분석이 끝나고 결정되지 않은 계약서만 제외할 수 있습니다.");
        }
        this.decisionStatus = ContractOcrDecisionStatus.DISCARDED;
    }

    /** 보존을 마친 draft가 보관본으로 활성화됐음을 문서에 반영한다. */
    public void markStoredActive() {
        storedDocumentStatus = ContractOcrStoredDocumentStatus.ACTIVE;
    }

    /** 문서 경로 삭제가 끝나 보관본 참조를 비운다. */
    public void clearStoredDocument() {
        storedDocumentStatus = null;
    }

    /** 현재 실행이 worker에 선점되면 분석 진행 중으로 표시한다. 다른 실행이나 끝난 실행은 바꾸지 않는다. */
    public void markProcessing(UUID attemptId) {
        if (attemptId.equals(currentAttemptPublicId)
                && (currentAttemptStatus == ContractOcrAttemptStatus.QUEUED
                        || currentAttemptStatus == ContractOcrAttemptStatus.DISPATCHED
                        || currentAttemptStatus == ContractOcrAttemptStatus.PROCESSING)) {
            this.analysisStatus = ContractOcrAnalysisStatus.PROCESSING;
            this.currentAttemptStatus = ContractOcrAttemptStatus.PROCESSING;
        }
    }

    /** 현재 실행의 완료 산출물을 보존 대기로 넘긴다. 처리 중인 현재 실행이 아니면 거절한다. */
    public boolean markFinalizing(UUID attemptId) {
        if (!attemptId.equals(currentAttemptPublicId)
                || currentAttemptStatus != ContractOcrAttemptStatus.PROCESSING
                || analysisStatus != ContractOcrAnalysisStatus.PROCESSING) {
            return false;
        }
        analysisStatus = ContractOcrAnalysisStatus.STORING;
        analysisStage = ContractOcrAnalysisStage.STORAGE;
        currentAttemptStatus = ContractOcrAttemptStatus.FINALIZING;
        storedDocumentStatus = ContractOcrStoredDocumentStatus.STORING;
        return true;
    }

    /** 보존이 끝난 현재 실행의 결과를 검수 대기로 확정한다. */
    public void markReviewRequired(UUID attemptId, int warningCount) {
        if (attemptId.equals(currentAttemptPublicId) && currentAttemptStatus == ContractOcrAttemptStatus.FINALIZING) {
            this.analysisStatus = ContractOcrAnalysisStatus.REVIEW_REQUIRED;
            this.currentAttemptStatus = ContractOcrAttemptStatus.SUCCEEDED;
            this.storedDocumentStatus = ContractOcrStoredDocumentStatus.ACTIVE;
            this.warningCount = warningCount;
            this.errorType = null;
            this.errorRetryable = null;
            this.retryAvailableAt = null;
        }
    }

    /** 현재 실행의 실패를 재시도 가능 여부와 함께 기록한다. 이미 보존 단계로 넘어간 실행이나 다른 실행은 바꾸지 않는다. */
    public boolean markFailed(UUID attemptId, ContractOcrFailureType failureType, boolean retryable, Instant retryAt) {
        if (attemptId.equals(currentAttemptPublicId)
                && (currentAttemptStatus == ContractOcrAttemptStatus.QUEUED
                        || currentAttemptStatus == ContractOcrAttemptStatus.DISPATCHED
                        || currentAttemptStatus == ContractOcrAttemptStatus.PROCESSING)) {
            this.analysisStatus =
                    retryable ? ContractOcrAnalysisStatus.RETRYABLE_FAILED : ContractOcrAnalysisStatus.FINAL_FAILED;
            this.currentAttemptStatus = ContractOcrAttemptStatus.FAILED;
            this.errorType = failureType;
            this.errorRetryable = retryable;
            this.retryAvailableAt = retryable ? local(retryAt) : null;
            return true;
        }
        return false;
    }

    /** core {@code ContractDocument#isAnalysisTerminal()}과 같이 검수 대기·실패를 분석 종료로 본다. */
    public boolean isAnalysisTerminal() {
        return analysisStatus == ContractOcrAnalysisStatus.REVIEW_REQUIRED
                || analysisStatus == ContractOcrAnalysisStatus.RETRYABLE_FAILED
                || analysisStatus == ContractOcrAnalysisStatus.FINAL_FAILED;
    }

    /** core {@code ContractDocument#isRetryableAt}과 같이 미결정 재시도 가능 실패이고 재시도 가능 시각(UTC)이 지났는지 본다. */
    public boolean isRetryableAt(Instant now) {
        return decisionStatus == ContractOcrDecisionStatus.PENDING
                && analysisStatus == ContractOcrAnalysisStatus.RETRYABLE_FAILED
                && retryAvailableAtInstant() != null
                && !retryAvailableAtInstant().isAfter(now);
    }

    public Instant retryAvailableAtInstant() {
        return retryAvailableAt == null ? null : retryAvailableAt.toInstant(ZoneOffset.UTC);
    }

    /** 관리자 검수 대기 전이다. core 전이에 더해 관리자만 기록하는 반려 사유도 비운다. */
    private void awaitManualReviewWithoutRejection() {
        awaitManualReview();
        rejectionReason = null;
        rejectionNotificationMessage = null;
    }

    private static LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
