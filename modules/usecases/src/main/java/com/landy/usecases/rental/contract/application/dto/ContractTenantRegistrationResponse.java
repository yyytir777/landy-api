package com.landy.usecases.rental.contract.application.dto;

import java.util.UUID;

import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;

/**
 * 계약서 확정 입력 기반 임차인 등록 결과로 생성된 tenant와 document decision을 전달한다.
 */
public record ContractTenantRegistrationResponse(
        UUID documentId, Long tenantId, ExternalContractDecisionStatus decisionStatus) {

    public static ContractTenantRegistrationResponse of(
            UUID documentId, Long tenantId, ExternalContractDecisionStatus decisionStatus) {
        return new ContractTenantRegistrationResponse(documentId, tenantId, decisionStatus);
    }
}
