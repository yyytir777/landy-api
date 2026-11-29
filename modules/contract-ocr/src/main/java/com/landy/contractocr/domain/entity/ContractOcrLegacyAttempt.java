package com.landy.contractocr.domain.entity;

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

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrAnalysisStage;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * 배포 전에 시작한 worker 실행 1회다. 새 attempt는 더 만들지 않고, 이미 생성된 실행의 선점·완료·실패·시간 초과만 기록한다.
 * 사용자 흐름은 이 테이블을 매핑하지 않으며 탈퇴 정리만 사용자 경로와 관리자가 JDBC로 삭제 표시한다.
 */
@Entity(name = "ContractOcrLegacyAttempt")
@Table(name = "contract_ocr_attempts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrLegacyAttempt extends ContractOcrBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_attempt_id")
    private Long contractAttemptId;

    @Column(name = "attempt_public_id", nullable = false)
    private UUID attemptPublicId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "job_public_id", nullable = false)
    private UUID jobPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false)
    private ContractOcrAnalysisStage stage;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractOcrAttemptStatus status;

    @Column(name = "deadline_at")
    private LocalDateTime deadlineAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "invocation_id", length = 128)
    private String invocationId;

    @Column(name = "claimed_at")
    private LocalDateTime claimedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_type")
    private ContractOcrFailureType failureType;

    @Column(name = "retryable")
    private Boolean retryable;

    @Column(name = "retry_count", nullable = false)
    private Integer retryCount;

    public boolean claim(String requestedInvocationId, Instant now) {
        if (requestedInvocationId == null || requestedInvocationId.isBlank()) {
            throw new IllegalArgumentException("invocation id는 필수입니다.");
        }
        if (status == ContractOcrAttemptStatus.SUCCEEDED
                || status == ContractOcrAttemptStatus.FAILED
                || status == ContractOcrAttemptStatus.FINALIZING
                || deadlineAtInstant() == null
                || !deadlineAtInstant().isAfter(now)) {
            return false;
        }
        if (invocationId != null) {
            return invocationId.equals(requestedInvocationId) && status == ContractOcrAttemptStatus.PROCESSING;
        }
        if (status != ContractOcrAttemptStatus.QUEUED && status != ContractOcrAttemptStatus.DISPATCHED) {
            return false;
        }
        invocationId = requestedInvocationId;
        claimedAt = local(now);
        this.status = ContractOcrAttemptStatus.PROCESSING;
        this.startedAt = local(now);
        return true;
    }

    public boolean acceptsCallback(String requestedInvocationId) {
        return invocationId != null && invocationId.equals(requestedInvocationId);
    }

    public boolean markFinalizing(String requestedInvocationId) {
        if (!acceptsCallback(requestedInvocationId) || status != ContractOcrAttemptStatus.PROCESSING) {
            return false;
        }
        status = ContractOcrAttemptStatus.FINALIZING;
        return true;
    }

    public void markSucceeded(Instant now) {
        if (status == ContractOcrAttemptStatus.SUCCEEDED) {
            return;
        }
        if (status != ContractOcrAttemptStatus.FINALIZING) {
            throw new IllegalStateException("finalizing attempt만 성공 처리할 수 있습니다.");
        }
        this.status = ContractOcrAttemptStatus.SUCCEEDED;
        this.completedAt = local(now);
        this.failureType = null;
        this.retryable = false;
    }

    public boolean markFailed(
            String requestedInvocationId, ContractOcrFailureType failureType, boolean retryable, Instant now) {
        if (!acceptsCallback(requestedInvocationId) || status != ContractOcrAttemptStatus.PROCESSING) {
            return false;
        }
        markFailed(failureType, retryable, now);
        return true;
    }

    public void markTimedOut(ContractOcrFailureType failureType, Instant now) {
        if (status != ContractOcrAttemptStatus.QUEUED
                && status != ContractOcrAttemptStatus.DISPATCHED
                && status != ContractOcrAttemptStatus.PROCESSING) {
            return;
        }
        markFailed(failureType, true, now);
    }

    private void markFailed(ContractOcrFailureType failureType, boolean retryable, Instant now) {
        this.status = ContractOcrAttemptStatus.FAILED;
        this.completedAt = local(now);
        this.failureType = failureType;
        this.retryable = retryable;
    }

    public Instant deadlineAtInstant() {
        return deadlineAt == null ? null : deadlineAt.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
