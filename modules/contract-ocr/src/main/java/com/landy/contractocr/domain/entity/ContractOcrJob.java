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
import jakarta.persistence.Version;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrJobStatus;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * 계약서 업로드 묶음(job)의 집계 상태다. 행 생성과 제출은 사용자 경로(core)가 같은 테이블의 별도 엔티티로 수행하고, 이
 * 엔티티는 문서 상태에 따른 집계 재계산과 결과 알림 적재 표시만 기록한다.
 *
 * <p>같은 행을 매핑하는 엔티티들과 {@code row_version}을 공유하고 집계는 같은 행의 PESSIMISTIC_WRITE 잠금 아래에서 한다.
 * 업무 시각(만료·제출·완료·결과 알림)은 core와 같이 UTC 벽시계로 저장한다. 같은 테이블을 매핑하는 엔티티들이 테스트 H2
 * 스키마를 함께 만들므로 공통 컬럼 정의는 core와 같게 둔다.
 */
@Entity(name = "ContractOcrJob")
@Table(name = "contract_uploads")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrJob extends ContractOcrBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_job_id")
    private Long contractJobId;

    @Column(name = "job_public_id", nullable = false, updatable = false)
    private UUID jobPublicId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false, updatable = false)
    private Long propertyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractOcrJobStatus status;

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

    /** 처리 중인 문서가 생기면 다시 진행 중으로 열고 다음 완료 사이클에서 결과 푸시를 다시 보낼 수 있게 한다. */
    public void markProcessing(Instant now, Instant newExpiresAt) {
        this.status = ContractOcrJobStatus.PROCESSING;
        if (this.committedAt == null) {
            this.committedAt = local(now);
        }
        this.completedAt = null;
        this.resultNotifiedAt = null;
        this.expiresAt = local(newExpiresAt);
    }

    /** 결과 알림 적재 또는 전부 무알림 종결을 마쳐 더 이상 결과 회수가 필요 없음을 표시한다. */
    public void markResultNotified(Instant now) {
        this.resultNotifiedAt = local(now);
    }

    public void markCompleted(Instant now, Instant newExpiresAt) {
        this.status = ContractOcrJobStatus.COMPLETED;
        this.completedAt = local(now);
        this.expiresAt = local(newExpiresAt);
    }

    /** core {@code ContractJob#reconcile}과 같이 처리 중 문서 여부로 진행·완료를 다시 정한다. 완료 상태여도 매번 다시 쓴다. */
    public void reconcile(
            boolean hasInFlightDocument, Instant now, Instant processingExpiresAt, Instant completedExpiresAt) {
        if (hasInFlightDocument) {
            markProcessing(now, processingExpiresAt);
            return;
        }
        markCompleted(now, completedExpiresAt);
    }

    private static LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
