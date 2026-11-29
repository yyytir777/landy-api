package com.landy.core.rental.contract.domain.entity;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * idempotency key와 payload hash를 저장해 같은 요청의 재처리와 충돌을 판정한다.
 */
@Entity
@Table(name = "contract_idempotency_receipts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractIdempotencyReceipt extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_idempotency_receipt_id")
    private Long contractIdempotencyReceiptId;

    @Column(name = "scope", nullable = false, length = 80)
    private String scope;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "resource_public_id", nullable = false)
    private UUID resourcePublicId;

    @Column(name = "idempotency_key_hash", nullable = false, length = 128)
    private String idempotencyKeyHash;

    @Column(name = "payload_hash", nullable = false, length = 128)
    private String payloadHash;

    @Column(name = "response_resource_public_id")
    private UUID responseResourcePublicId;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    public static ContractIdempotencyReceipt create(
            String scope,
            Long userId,
            UUID resourceId,
            String idempotencyKeyHash,
            String payloadHash,
            UUID responseResourceId,
            Instant expiresAt) {
        ContractIdempotencyReceipt receipt = new ContractIdempotencyReceipt();
        receipt.scope = scope;
        receipt.userId = userId;
        receipt.resourcePublicId = resourceId;
        receipt.idempotencyKeyHash = idempotencyKeyHash;
        receipt.payloadHash = payloadHash;
        receipt.responseResourcePublicId = responseResourceId;
        receipt.expiresAt = LocalDateTime.ofInstant(expiresAt, ZoneOffset.UTC);
        return receipt;
    }

    public UUID replay(String requestedPayloadHash) {
        if (!payloadHash.equals(requestedPayloadHash)) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        }
        return responseResourcePublicId;
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.toInstant(ZoneOffset.UTC).isAfter(now);
    }
}
