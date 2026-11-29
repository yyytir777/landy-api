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

import com.landy.contractocr.domain.type.ContractOcrLegacyActionStatus;
import com.landy.contractocr.domain.type.ContractOcrLegacyActionType;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * 이전 manual worker 결과의 보존 뒤 자동 등록처럼 DB transaction 밖에서 이어지는 후속 액션을
 * 프로세스 재기동과 일시 장애에도 복구할 수 있게 보존한다. 사용자 흐름은 이 테이블을 매핑하지 않는다.
 */
@Entity(name = "ContractOcrLegacyActionOutboxEvent")
@Table(name = "contract_ocr_action_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrLegacyActionOutboxEvent extends ContractOcrBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_action_outbox_id")
    private Long contractActionOutboxId;

    @Column(name = "operation_key", nullable = false, length = 200)
    private String operationKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false)
    private ContractOcrLegacyActionType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractOcrLegacyActionStatus status;

    @Column(name = "job_public_id", nullable = false)
    private UUID jobPublicId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "attempt_public_id", nullable = false)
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

    public static ContractOcrLegacyActionOutboxEvent autoRegister(
            UUID jobId, UUID documentId, UUID attemptId, String payloadJson, Instant now) {
        ContractOcrLegacyActionOutboxEvent event = new ContractOcrLegacyActionOutboxEvent();
        event.operationKey = "AUTO_REGISTER:" + attemptId;
        event.operationType = ContractOcrLegacyActionType.AUTO_REGISTER;
        event.status = ContractOcrLegacyActionStatus.PENDING;
        event.jobPublicId = jobId;
        event.documentPublicId = documentId;
        event.attemptPublicId = attemptId;
        event.payloadJson = payloadJson;
        event.availableAt = local(now);
        event.attempts = 0;
        return event;
    }

    public void claim(Instant now) {
        status = ContractOcrLegacyActionStatus.PROCESSING;
        lastAttemptedAt = local(now);
    }

    public void succeed(Instant now) {
        status = ContractOcrLegacyActionStatus.SUCCEEDED;
        attempts++;
        completedAt = local(now);
        lastErrorCode = null;
        lastErrorMessage = null;
    }

    public void fail(Instant now, String errorCode, String errorMessage, Instant nextAttemptAt) {
        status = ContractOcrLegacyActionStatus.FAILED;
        attempts++;
        lastAttemptedAt = local(now);
        availableAt = local(nextAttemptAt);
        lastErrorCode = errorCode;
        lastErrorMessage = truncate(errorMessage);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 500 ? value : value.substring(0, 500);
    }

    private static LocalDateTime local(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
