package com.landy.admin.implementation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractRegistrationPayload;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.application.dto.AdminTenantRegistrationCommand;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.infra.persistence.AdminTenantRepository;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrTenantRegistrationReceipt;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrTenantRegistrationReceiptRepository;

/**
 * 검토가 끝난 계약서 값으로 관리자가 사용자 대신 임차인을 등록하고 문서 결정을 REGISTERED로 확정한다. 관리자 수동 검수와 배포 전에
 * 시작한 worker 결과의 자동 등록이 쓴다.
 *
 * <p>사용자 앱의 계약서 등록과 같은 행을 같은 순서로 쓴다: 소유 문서를 잠그고, 등록 영수증이 있으면 같은 키·payload만 기존
 * 임차인으로 재생한다. 처음 등록이면 검수 대기·미결정 상태와 등록 값을 확인한 뒤 임차인 생성, 문서 결정, 영수증, 업로드 묶음 집계,
 * 결과 알림 적재를 한 트랜잭션으로 확정한다. 영수증의 키 해시와 payload 해시는 사용자 경로와 같은 바이트에서 나와야 같은 등록의
 * 재요청이 재생된다. 잠금 순서는 사용자 → 문서 → 건물 → (호실) → 임차인 → job이다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractTenantRegistration {

    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrTenantRegistrationReceiptRepository contractOcrTenantRegistrationReceiptRepository;
    private final AdminContractRegistrationValues adminContractRegistrationValues;
    private final AdminTenantRegistrar adminTenantRegistrar;
    private final ContractOcrRequestHasher contractOcrRequestHasher;
    private final ContractOcrJobReconciler contractOcrJobReconciler;
    private final ContractOcrJobResultRecorder contractOcrJobResultRecorder;
    private final AdminContractPropertyResolver adminContractPropertyResolver;
    private final AdminTenantRepository adminTenantRepository;
    private final AdminUsageSettlement adminUsageSettlement;

    /** 소유 문서를 잠그고 영수증으로 같은 등록 요청을 재생한다. 처음 등록은 검수값 검증 후 임차인·문서 결정·영수증·전체 완료 알림을 함께 확정한다. */
    @Transactional
    public AdminContractRegistrationResult register(
            Long userId, UUID jobId, UUID documentId, String idempotencyKey, ContractOcrRegistrationPayload payload) {
        return register(userId, jobId, documentId, idempotencyKey, payload, null);
    }

    @Transactional
    public AdminContractRegistrationResult register(
            Long userId,
            UUID jobId,
            UUID documentId,
            String idempotencyKey,
            ContractOcrRegistrationPayload payload,
            AdminContractPropertySelection propertySelection) {
        adminUsageSettlement.lockAccount(userId);
        if (propertySelection != null && !propertySelection.hasChanges()) {
            propertySelection = null;
        }
        String idempotencyKeyHash = contractOcrRequestHasher.hashIdempotencyKey(idempotencyKey);
        Object hashPayload =
                propertySelection == null ? payload : new AdminContractRegistrationPayload(payload, propertySelection);
        String payloadHash = contractOcrRequestHasher.hashPayload(hashPayload);
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .filter(candidate -> candidate.getJobPublicId().equals(jobId))
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        // 등록 영수증이 있으면 같은 키·payload만 기존 tenantId로 재생하고 중복 생성을 막는다.
        Optional<ContractOcrTenantRegistrationReceipt> existing =
                contractOcrTenantRegistrationReceiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(
                        userId, documentId);
        if (existing.isPresent()) {
            Long tenantId = existing.get().replay(idempotencyKeyHash, payloadHash);
            Long propertyId = adminTenantRepository
                    .findById(tenantId)
                    .map(AdminTenant::getPropertyId)
                    .orElse(null);
            return new AdminContractRegistrationResult(documentId, tenantId, propertyId);
        }
        if (document.getAnalysisStatus() != ContractOcrAnalysisStatus.REVIEW_REQUIRED
                || document.getDecisionStatus() != ContractOcrDecisionStatus.PENDING) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        }

        ContractOcrDraftValues resolvedValues =
                adminContractRegistrationValues.resolveRegistrationFields(userId, documentId, payload.values());
        ContractOcrDraftValues values = adminContractRegistrationValues.validate(resolvedValues);
        Long propertyId = propertySelection == null
                ? document.getPropertyId()
                : adminContractPropertyResolver.resolve(userId, document.getPropertyId(), propertySelection);
        Long tenantId = adminTenantRegistrar.create(
                userId, tenantCommand(values, payload.notifyEnabled(), propertyId, payload.allowContractOverlap()));
        // 임차인 생성과 문서 결정, 멱등 영수증을 한 트랜잭션으로 확정한다.
        document.markRegistered(tenantId);
        adminUsageSettlement.settle(userId, AdminUsageFeature.CONTRACT_REGISTRATION, documentId.toString(), true);
        contractOcrTenantRegistrationReceiptRepository.save(ContractOcrTenantRegistrationReceipt.create(
                documentId, userId, idempotencyKeyHash, payloadHash, tenantId));
        contractOcrJobReconciler.reconcile(jobId);
        contractOcrJobResultRecorder.recordIfSettled(jobId);
        return new AdminContractRegistrationResult(documentId, tenantId, propertyId);
    }

    /**
     * 검증한 초안 값을 임차인 등록 입력으로 옮긴다. 비어 있는 청구 시점·주기·계약 유형은 사용자 경로와 같이 선불·월 주기·주거로,
     * 주차 이용은 계약 유형으로 해석한다. 건물은 관리자 선택 또는 제출 문서의 건물이고, 납부일 알림톡 설정은 등록 기본값(꺼짐)을 쓴다.
     */
    private static AdminTenantRegistrationCommand tenantCommand(
            ContractOcrDraftValues values, boolean notifyEnabled, Long propertyId, boolean allowContractOverlap) {
        return new AdminTenantRegistrationCommand(
                values.name(),
                values.roomNumber(),
                values.phone(),
                values.rentPrice(),
                values.maintenanceFee(),
                values.depositAmount(),
                values.paymentDay(),
                AdminBillingTiming.valueOf(values.resolvedBillingTiming().name()),
                AdminRentChargeFrequency.valueOf(
                        values.resolvedRentBillingCycle().name()),
                values.startDate(),
                values.endDate(),
                notifyEnabled,
                propertyId,
                AdminContractType.valueOf(values.resolvedContractType().name()),
                values.resolvedParkingEnabled(),
                values.vehicleNumber(),
                null,
                allowContractOverlap);
    }
}
