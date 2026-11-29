package com.landy.core.rental.contract.implementation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractTenantRegistrationReceipt;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractTenantRegistrationReceiptRepository;
import com.landy.core.rental.tenant.implementation.TenantRegistrationManager;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationResponse;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;

/**
 * 검토 완료된 draft 값을 Tenant로 등록하고 document decision을 REGISTERED로 확정한다.
 */
@Component
@RequiredArgsConstructor
public class ContractTenantRegistrationManager {

    private final UsageAllowanceManager usageAllowanceManager;

    private final ContractDocumentRepository contractDocumentRepository;
    private final ContractTenantRegistrationReceiptRepository contractTenantRegistrationReceiptRepository;
    private final ContractRegistrationValuesResolver contractRegistrationValuesResolver;
    private final TenantRegistrationManager tenantRegistrationManager;
    private final ContractRequestHasher contractRequestHasher;
    private final ContractJobReconciler contractJobReconciler;
    private final ContractJobResultRecorder contractJobResultRecorder;

    /** 소유 문서를 잠그고 영수증으로 동일 등록 요청을 재생한다. 최초 등록은 검수값 검증 후 임차인·문서 결정·영수증·전체 완료 알림을 함께 확정한다. */
    @Transactional
    public ContractTenantRegistrationResponse register(
            Long userId,
            String jobIdValue,
            String documentIdValue,
            String idempotencyKey,
            ContractTenantRegistrationCommand command) {
        usageAllowanceManager.lockAccount(userId);
        UUID jobId = ContractIdentifiers.parse(jobIdValue);
        UUID documentId = ContractIdentifiers.parse(documentIdValue);
        String idempotencyKeyHash = contractRequestHasher.hashIdempotencyKey(idempotencyKey);
        String payloadHash = contractRequestHasher.hashPayload(command);
        ContractDocument document = contractDocumentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .filter(candidate -> candidate.getJobPublicId().equals(jobId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        // 등록 영수증이 있으면 같은 키·payload만 기존 tenantId로 재생하고 중복 생성을 막는다.
        Optional<ContractTenantRegistrationReceipt> existing =
                contractTenantRegistrationReceiptRepository.findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(
                        userId, documentId);
        if (existing.isPresent()) {
            Long tenantId = existing.get().replay(idempotencyKeyHash, payloadHash);
            return ContractTenantRegistrationResponse.of(
                    documentId, tenantId, ExternalContractDecisionStatus.REGISTERED);
        }
        if (document.getAnalysisStatus() != ContractAnalysisStatus.REVIEW_REQUIRED
                || document.getDecisionStatus() != ContractDecisionStatus.PENDING) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);
        }

        ContractDraftValues resolvedValues =
                contractRegistrationValuesResolver.resolveRegistrationFields(userId, documentId, command.values());
        ContractDraftValues values = contractRegistrationValuesResolver.validate(resolvedValues);
        CreateTenantCommand createTenantCommand = new CreateTenantCommand(
                values.name(),
                values.roomNumber(),
                values.phone(),
                values.rentPrice(),
                values.maintenanceFee(),
                values.depositAmount(),
                values.paymentDay(),
                values.resolvedBillingTiming(),
                values.resolvedRentBillingCycle(),
                values.startDate(),
                values.endDate(),
                command.notifyEnabled(),
                document.getPropertyId(),
                values.resolvedContractType(),
                values.resolvedParkingEnabled(),
                values.vehicleNumber(),
                null,
                command.allowContractOverlap());
        Long tenantId = tenantRegistrationManager.create(userId, createTenantCommand);
        // 임차인 생성과 document 결정, 멱등 영수증을 한 트랜잭션으로 확정한다.
        document.markRegistered(tenantId);
        usageAllowanceManager.settle(userId, UsageFeature.CONTRACT_REGISTRATION, documentId.toString(), true);
        ContractTenantRegistrationReceipt receipt = ContractTenantRegistrationReceipt.builder()
                .documentPublicId(documentId)
                .userId(userId)
                .idempotencyKeyHash(idempotencyKeyHash)
                .payloadHash(payloadHash)
                .tenantId(tenantId)
                .build();
        contractTenantRegistrationReceiptRepository.save(receipt);
        contractJobReconciler.reconcile(jobId);
        contractJobResultRecorder.recordIfSettled(jobId);
        return ContractTenantRegistrationResponse.of(documentId, tenantId, ExternalContractDecisionStatus.REGISTERED);
    }
}
