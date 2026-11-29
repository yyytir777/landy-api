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

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrStorageOperationType;
import com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * S3 보존 태그 변경과 문서 경로 삭제를 DB 트랜잭션 밖에서 재시도하기 위한 contract_storage_outbox 행이다.
 *
 * <p>테이블은 두 파티션으로 나뉜다. {@code attempt_public_id}가 비어 있는 행(draft·원본 보존과 삭제)은 사용자 경로(core)와
 * contract-ocr가 같은 선점·확정 규칙으로 함께 처리하므로 작업 키·payload·상태 전이·시각 의미를 core와 글자까지 같게 둔다.
 * {@code attempt_public_id}가 있는 행(배포 전에 시작한 worker 실행의 산출물 보존)은 contract-ocr만 처리한다.
 *
 * <p>업무 시각({@code available_at}·{@code last_attempted_at}·{@code completed_at})은 UTC 벽시계, 감사 시각은 contract-ocr
 * Clock(KST)이다. 같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 함께 만들므로 공통 컬럼 정의는 core와 같게 둔다.
 */
@Entity(name = "ContractOcrStorageOutboxEvent")
@Table(name = "contract_storage_outbox")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrStorageOutboxEvent extends ContractOcrBaseEntity {

    private static final int ERROR_MESSAGE_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_storage_outbox_id")
    private Long contractStorageOutboxId;

    @Column(name = "operation_key", nullable = false, length = 200, updatable = false)
    private String operationKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, updatable = false)
    private ContractOcrStorageOperationType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractOcrStorageOutboxStatus status;

    @Column(name = "job_public_id", updatable = false)
    private UUID jobPublicId;

    @Column(name = "document_public_id", nullable = false, updatable = false)
    private UUID documentPublicId;

    // 사용자·관리자 작업은 비워 둔다. 선점 쿼리가 이 컬럼으로 두 파티션을 나눈다.
    @Column(name = "attempt_public_id", updatable = false)
    private UUID attemptPublicId;

    @Column(name = "payload_json", nullable = false, columnDefinition = "TEXT", updatable = false)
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

    /**
     * 검수 draft revision의 보존 작업이다. 작업 키({@code PROMOTE:DRAFT:<문서>:<revision>:<checksum>})는 사용자 경로가 SQL에서
     * 보관 문서 컬럼으로 다시 만들어 비교하므로 한 글자도 바꾸지 않는다.
     */
    public static ContractOcrStorageOutboxEvent promoteDraft(
            UUID documentId, int revision, String checksum, String payloadJson, Instant now) {
        return create(
                "PROMOTE:DRAFT:" + documentId + ":" + revision + ":" + checksum,
                ContractOcrStorageOperationType.PROMOTE_ARTIFACTS,
                null,
                documentId,
                null,
                payloadJson,
                now);
    }

    /** core와 같은 원본 전용 보존 작업이다. 검수 초안 활성화 없이 업로드 때 고정한 객체 버전만 보존한다. */
    public static ContractOcrStorageOutboxEvent promoteSources(
            UUID jobId, UUID documentId, String payloadJson, Instant now) {
        return create(
                "PROMOTE:SOURCES:" + documentId,
                ContractOcrStorageOperationType.PROMOTE_ARTIFACTS,
                jobId,
                documentId,
                null,
                payloadJson,
                now);
    }

    /** 문서 경로 전체의 삭제 작업이다. 작업 키({@code PURGE:<문서>})는 삭제된 행까지 포함해 문서당 하나다. */
    public static ContractOcrStorageOutboxEvent purge(UUID documentId, String payloadJson, Instant now) {
        return create(
                "PURGE:" + documentId,
                ContractOcrStorageOperationType.PURGE_PREFIX,
                null,
                documentId,
                null,
                payloadJson,
                now);
    }

    /** 배포 전에 시작한 worker 실행 하나의 산출물 보존 작업이다. 작업 키는 배포 전 행과 같은 {@code PROMOTE:<attemptId>}다. */
    public static ContractOcrStorageOutboxEvent promoteAttempt(
            UUID jobId, UUID documentId, UUID attemptId, String payloadJson, Instant now) {
        return create(
                "PROMOTE:" + attemptId,
                ContractOcrStorageOperationType.PROMOTE_ARTIFACTS,
                jobId,
                documentId,
                attemptId,
                payloadJson,
                now);
    }

    private static ContractOcrStorageOutboxEvent create(
            String operationKey,
            ContractOcrStorageOperationType operationType,
            UUID jobId,
            UUID documentId,
            UUID attemptId,
            String payloadJson,
            Instant now) {
        ContractOcrStorageOutboxEvent event = new ContractOcrStorageOutboxEvent();
        event.operationKey = operationKey;
        event.operationType = operationType;
        event.status = ContractOcrStorageOutboxStatus.PENDING;
        event.jobPublicId = jobId;
        event.documentPublicId = documentId;
        event.attemptPublicId = attemptId;
        event.payloadJson = payloadJson;
        event.availableAt = local(now);
        event.attempts = 0;
        return event;
    }

    public void claim(Instant now) {
        status = ContractOcrStorageOutboxStatus.PROCESSING;
        lastAttemptedAt = local(now);
    }

    public void succeed(Instant now) {
        status = ContractOcrStorageOutboxStatus.SUCCEEDED;
        attempts++;
        completedAt = local(now);
        lastErrorCode = null;
        lastErrorMessage = null;
    }

    public void fail(Instant now, String errorCode, String errorMessage, Instant nextAttemptAt) {
        status = ContractOcrStorageOutboxStatus.FAILED;
        attempts++;
        lastAttemptedAt = local(now);
        availableAt = local(nextAttemptAt);
        lastErrorCode = errorCode;
        lastErrorMessage = truncate(errorMessage);
    }

    /** 완료된 작업은 그대로 두고, 실패했거나 대기 중인 작업만 즉시 재시도할 수 있게 한다. */
    public void requeue(Instant now) {
        if (status == ContractOcrStorageOutboxStatus.SUCCEEDED) {
            return;
        }
        status = ContractOcrStorageOutboxStatus.FAILED;
        availableAt = local(now);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= ERROR_MESSAGE_LENGTH
                ? value
                : value.substring(0, ERROR_MESSAGE_LENGTH);
    }

    private static LocalDateTime local(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
