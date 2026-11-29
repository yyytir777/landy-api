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

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.contract.domain.type.ContractStorageOperationType;
import com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus;

/**
 * S3 artifact 보관 tag 변경과 prefix 삭제를 DB transaction 밖에서 재시도하기 위한 outbox row다.
 *
 * <p>배포 전에 시작한 worker attempt의 산출물 보존 작업({@code attempt_public_id}가 있는 행)은 같은 테이블에 남아 있지만
 * contract-ocr가 별도 엔티티로 적재·선점·확정한다. 이 엔티티는 사용자 흐름의 원본·draft 보존과 삭제만 만들고 선점한다.
 */
@Entity
@Table(name = "contract_storage_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractStorageOutboxEvent extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_storage_outbox_id")
    private Long contractStorageOutboxId;

    @Column(name = "operation_key", nullable = false, length = 200)
    private String operationKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false)
    private ContractStorageOperationType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractStorageOutboxStatus status;

    @Column(name = "job_public_id")
    private UUID jobPublicId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    // 사용자 흐름 작업은 이 값을 비워 둔다. 선점 쿼리가 이 컬럼으로 이전 attempt 작업을 제외한다.
    @Getter(AccessLevel.NONE)
    @Column(name = "attempt_public_id")
    private UUID attemptPublicId;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "available_at", nullable = false)
    private LocalDateTime availableAt;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    @Column(name = "last_attempted_at")
    private LocalDateTime lastAttemptedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "last_error_code", length = 100)
    private String lastErrorCode;

    @Column(name = "last_error_message", length = 500)
    private String lastErrorMessage;

    public static ContractStorageOutboxEvent promoteDraft(
            UUID documentId, int revision, String checksum, String payloadJson, Instant now) {
        return create(
                "PROMOTE:DRAFT:" + documentId + ":" + revision + ":" + checksum,
                ContractStorageOperationType.PROMOTE_ARTIFACTS,
                null,
                documentId,
                payloadJson,
                now);
    }

    public static ContractStorageOutboxEvent promoteSources(
            UUID jobId, UUID documentId, String payloadJson, Instant now) {
        return create(
                "PROMOTE:SOURCES:" + documentId,
                ContractStorageOperationType.PROMOTE_ARTIFACTS,
                jobId,
                documentId,
                payloadJson,
                now);
    }

    public static ContractStorageOutboxEvent purge(UUID documentId, String payloadJson, Instant now) {
        return create(
                "PURGE:" + documentId, ContractStorageOperationType.PURGE_PREFIX, null, documentId, payloadJson, now);
    }

    private static ContractStorageOutboxEvent create(
            String operationKey,
            ContractStorageOperationType operationType,
            UUID jobId,
            UUID documentId,
            String payloadJson,
            Instant now) {
        ContractStorageOutboxEvent event = new ContractStorageOutboxEvent();
        event.operationKey = operationKey;
        event.operationType = operationType;
        event.status = ContractStorageOutboxStatus.PENDING;
        event.jobPublicId = jobId;
        event.documentPublicId = documentId;
        event.payloadJson = payloadJson;
        event.availableAt = local(now);
        event.attempts = 0;
        return event;
    }

    public void claim(Instant now) {
        status = ContractStorageOutboxStatus.PROCESSING;
        lastAttemptedAt = local(now);
    }

    public void succeed(Instant now) {
        status = ContractStorageOutboxStatus.SUCCEEDED;
        attempts++;
        completedAt = local(now);
        lastErrorCode = null;
        lastErrorMessage = null;
    }

    public void fail(Instant now, String errorCode, String errorMessage, Instant nextAttemptAt) {
        status = ContractStorageOutboxStatus.FAILED;
        attempts++;
        lastAttemptedAt = local(now);
        availableAt = local(nextAttemptAt);
        lastErrorCode = errorCode;
        lastErrorMessage = truncate(errorMessage);
    }

    public void requeue(Instant now) {
        if (status == ContractStorageOutboxStatus.SUCCEEDED) {
            return;
        }
        status = ContractStorageOutboxStatus.FAILED;
        availableAt = local(now);
    }

    public Instant availableAtInstant() {
        return availableAt.toInstant(ZoneOffset.UTC);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 500 ? value : value.substring(0, 500);
    }

    private static LocalDateTime local(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
