package com.landy.contractocr.domain.entity;

import java.util.Objects;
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

import com.landy.contractocr.global.entity.ContractOcrBaseEntity;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;

/**
 * 계약서 확정 입력으로 임차인을 등록한 멱등 결과다. 사용자 앱 등록과 같은 행(문서당 하나, 삭제 행 포함 유일)을 쓰므로 키·payload
 * 해시 형식과 재생 판정은 core와 같다.
 *
 * <p>같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 함께 만들므로 컬럼 정의는 core와 같게 둔다.
 */
@Entity(name = "ContractOcrTenantRegistrationReceipt")
@Table(name = "contract_tenant_registration_receipts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrTenantRegistrationReceipt extends ContractOcrBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_tenant_registration_receipt_id")
    private Long contractTenantRegistrationReceiptId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "idempotency_key_hash", nullable = false)
    private String idempotencyKeyHash;

    @Column(name = "payload_hash", nullable = false)
    private String payloadHash;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    public static ContractOcrTenantRegistrationReceipt create(
            UUID documentPublicId, Long userId, String idempotencyKeyHash, String payloadHash, Long tenantId) {
        ContractOcrTenantRegistrationReceipt receipt = new ContractOcrTenantRegistrationReceipt();
        receipt.documentPublicId = documentPublicId;
        receipt.userId = userId;
        receipt.idempotencyKeyHash = idempotencyKeyHash;
        receipt.payloadHash = payloadHash;
        receipt.tenantId = tenantId;
        return receipt;
    }

    /** 같은 키와 같은 payload만 기존 임차인으로 재생한다. 키가 다르면 등록 불가, payload가 다르면 멱등 충돌이다. */
    public Long replay(String requestedIdempotencyKeyHash, String requestedPayloadHash) {
        if (!Objects.equals(idempotencyKeyHash, requestedIdempotencyKeyHash)) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        }
        if (!Objects.equals(payloadHash, requestedPayloadHash)) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        }
        return tenantId;
    }
}
