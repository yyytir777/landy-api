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

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;

/**
 * 계약서 분석 요청 전체를 나타내는 JPA entity다. 여러 document를 하나의 job으로 묶는다.
 */
@Entity
@Table(name = "contract_uploads")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractJob extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_job_id")
    private Long contractJobId;

    @Column(name = "job_public_id", nullable = false)
    private UUID jobPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractJobStatus status;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "committed_at")
    private LocalDateTime committedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    // 결과 알림을 적재했거나 모든 문서를 무알림으로 종결한 시각이다.
    @Column(name = "result_notified_at")
    private LocalDateTime resultNotifiedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private Long rowVersion;

    public static ContractJob create(UUID jobId, Long userId, Long propertyId, Instant now, Instant expiresAt) {
        ContractJob job = new ContractJob();
        job.jobPublicId = jobId;
        job.userId = userId;
        job.propertyId = propertyId;
        job.status = ContractJobStatus.UPLOADING;
        job.expiresAt = local(expiresAt);
        job.rowVersion = 0L;
        return job;
    }

    public void markProcessing(Instant now, Instant newExpiresAt) {
        this.status = ContractJobStatus.PROCESSING;
        if (this.committedAt == null) {
            this.committedAt = local(now);
        }
        this.completedAt = null;
        // 재시도로 job이 다시 열리면 다음 완료 사이클에서 결과 푸시를 다시 보낼 수 있어야 한다.
        this.resultNotifiedAt = null;
        this.expiresAt = local(newExpiresAt);
    }

    /** 결과 알림 적재 또는 전부 무알림 종결을 마쳐 더 이상 결과 회수가 필요 없음을 표시한다. */
    public void markResultNotified(Instant now) {
        this.resultNotifiedAt = local(now);
    }

    public void markCompleted(Instant now, Instant newExpiresAt) {
        this.status = ContractJobStatus.COMPLETED;
        this.completedAt = local(now);
        this.expiresAt = local(newExpiresAt);
    }

    public void reconcile(
            boolean hasInFlightDocument, Instant now, Instant processingExpiresAt, Instant completedExpiresAt) {
        if (hasInFlightDocument) {
            markProcessing(now, processingExpiresAt);
            return;
        }
        markCompleted(now, completedExpiresAt);
    }

    public Instant expiresAtInstant() {
        return instant(expiresAt);
    }

    public Instant committedAtInstant() {
        return instant(committedAt);
    }

    public Instant completedAtInstant() {
        return instant(completedAt);
    }

    private static LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.toInstant(ZoneOffset.UTC);
    }
}
