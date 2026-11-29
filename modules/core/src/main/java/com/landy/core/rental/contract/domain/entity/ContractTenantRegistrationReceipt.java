package com.landy.core.rental.contract.domain.entity;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 계약서 확정 입력으로 Tenant를 등록한 idempotent 결과를 보관한다.
 */
@Entity
@Table(name = "contract_tenant_registration_receipts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractTenantRegistrationReceipt extends BaseEntity {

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

    @Builder
    private ContractTenantRegistrationReceipt(
            UUID documentPublicId, Long userId, String idempotencyKeyHash, String payloadHash, Long tenantId) {
        this.documentPublicId = documentPublicId;
        this.userId = userId;
        this.idempotencyKeyHash = idempotencyKeyHash;
        this.payloadHash = payloadHash;
        this.tenantId = tenantId;
    }

    public Long replay(String requestedIdempotencyKeyHash, String requestedPayloadHash) {
        if (!Objects.equals(idempotencyKeyHash, requestedIdempotencyKeyHash)) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        }
        if (!Objects.equals(payloadHash, requestedPayloadHash)) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        }
        return tenantId;
    }
}
