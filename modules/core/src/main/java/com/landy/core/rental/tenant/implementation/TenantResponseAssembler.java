package com.landy.core.rental.tenant.implementation;

import java.time.YearMonth;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;

/** 목록·상세·수정 응답에 현재 계약과 최신 청구 정책 적용월을 같은 기준으로 담는다. */
@Component
@RequiredArgsConstructor
public class TenantResponseAssembler {

    private final TenantBillingPolicyManager tenantBillingPolicyManager;

    /** 임차인·호실 표시 정보에 최신 청구 조건 적용월을 조회해 상세·목록 응답을 완성한다. 추가 조회가 필요하므로 순수 DTO 변환과 구분한다. */
    public TenantResponse toTenantResponse(Tenant tenant, String roomName) {
        YearMonth latestPolicyMonth = tenantBillingPolicyManager.getLatestPolicyEffectiveMonth(tenant.getTenantId());
        return TenantResponse.of(
                tenant.getTenantId(),
                tenant.getPropertyId(),
                tenant.getRoomId(),
                tenant.getName(),
                roomName,
                tenant.getPhone(),
                tenant.getRentPrice(),
                tenant.getMaintenanceFee(),
                tenant.getDepositAmount(),
                tenant.getPaymentDay(),
                TenantContractMapper.toContract(tenant.getBillingTiming()),
                TenantContractMapper.toContract(tenant.getRentBillingCycle()),
                tenant.getStartDate(),
                tenant.getEndDate(),
                tenant.getNotifyEnabled(),
                latestPolicyMonth.toString(),
                TenantContractMapper.toContract(tenant.getContractType()),
                tenant.getParkingEnabled(),
                tenant.getVehicleNumber(),
                tenant.isDueAlimtalkEnabled());
    }

    /** 수정된 임차인과 호실 표시명에 최신 청구 조건 적용월을 결합해 변경 후 응답이 저장된 청구 이력을 반영하게 한다. */
    public UpdateTenantResponse toUpdateTenantResponse(Tenant tenant, String roomName) {
        YearMonth latestPolicyMonth = tenantBillingPolicyManager.getLatestPolicyEffectiveMonth(tenant.getTenantId());
        return UpdateTenantResponse.of(
                tenant.getTenantId(),
                tenant.getPropertyId(),
                tenant.getRoomId(),
                tenant.getName(),
                roomName,
                tenant.getPhone(),
                tenant.getRentPrice(),
                tenant.getMaintenanceFee(),
                tenant.getDepositAmount(),
                tenant.getPaymentDay(),
                TenantContractMapper.toContract(tenant.getBillingTiming()),
                TenantContractMapper.toContract(tenant.getRentBillingCycle()),
                tenant.getStartDate(),
                tenant.getEndDate(),
                tenant.getNotifyEnabled(),
                latestPolicyMonth.toString(),
                TenantContractMapper.toContract(tenant.getContractType()),
                tenant.getParkingEnabled(),
                tenant.getVehicleNumber(),
                tenant.isDueAlimtalkEnabled());
    }
}
