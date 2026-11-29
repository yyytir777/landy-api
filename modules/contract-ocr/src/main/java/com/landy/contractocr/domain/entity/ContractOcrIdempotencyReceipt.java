package com.landy.contractocr.domain.entity;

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

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.global.entity.ContractOcrBaseEntity;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;

/**
 * 멱등 키와 payload 해시를 저장해 같은 요청의 재처리와 충돌을 판정한다. 관리자 재시도는 사용자 앱 재시도와 같은 scope의 행을
 * 쓰므로 해시 형식·만료 시각(UTC 벽시계)·재생 판정을 core와 같게 둔다.
 *
 * <p>같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 함께 만들므로 컬럼 정의는 core와 같게 둔다.
 */
@Entity(name = "ContractOcrIdempotencyReceipt")
@Table(name = "contract_idempotency_receipts")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrIdempotencyReceipt extends ContractOcrBaseEntity {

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

    public static ContractOcrIdempotencyReceipt create(
            String scope,
            Long userId,
            UUID resourceId,
            String idempotencyKeyHash,
            String payloadHash,
            UUID responseResourceId,
            Instant expiresAt) {
        ContractOcrIdempotencyReceipt receipt = new ContractOcrIdempotencyReceipt();
        receipt.scope = scope;
        receipt.userId = userId;
        receipt.resourcePublicId = resourceId;
        receipt.idempotencyKeyHash = idempotencyKeyHash;
        receipt.payloadHash = payloadHash;
        receipt.responseResourcePublicId = responseResourceId;
        receipt.expiresAt = LocalDateTime.ofInstant(expiresAt, ZoneOffset.UTC);
        return receipt;
    }

    /** payload가 같으면 처음 응답한 리소스를 돌려주고, 다르면 멱등 충돌로 거절한다. */
    public UUID replay(String requestedPayloadHash) {
        if (!payloadHash.equals(requestedPayloadHash)) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        }
        return responseResourcePublicId;
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.toInstant(ZoneOffset.UTC).isAfter(now);
    }
}
