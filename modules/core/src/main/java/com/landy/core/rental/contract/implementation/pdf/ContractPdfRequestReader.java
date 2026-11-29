package com.landy.core.rental.contract.implementation.pdf;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.implementation.PropertyReader;
import com.landy.core.rental.tenant.implementation.TenantReader;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** 소유권을 확인한 최신 편집값을 사용한다. 과거 월의 청구 금액을 복원하는 다운로드가 아니다. */
@Component
@RequiredArgsConstructor
public class ContractPdfRequestReader {
    private final TenantReader tenantReader;
    private final PropertyReader propertyReader;
    private final ContractLandlordReader landlordReader;

    @Transactional(readOnly = true)
    public ContractPdfRequest read(Long userId, Long tenantId) {
        var tenant = tenantReader.getTenant(userId, tenantId);
        if (tenant.contractType() != ExternalContractType.ROOM
                || tenant.rentBillingCycle() != ExternalBillingCycle.MONTHLY) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
        var property = propertyReader.requireOwned(userId, tenant.propertyId());
        String landlordPhone = landlordReader.readPhone(userId);
        return new ContractPdfRequest(
                "rental-v2",
                landlordPhone,
                tenant.name(),
                tenant.phone(),
                property.getAddress(),
                tenant.roomNumber(),
                tenant.depositAmount(),
                tenant.rentPrice(),
                tenant.maintenanceFee(),
                tenant.paymentDay(),
                tenant.rentBillingCycle(),
                tenant.billingTiming(),
                tenant.startDate(),
                tenant.endDate());
    }
}
