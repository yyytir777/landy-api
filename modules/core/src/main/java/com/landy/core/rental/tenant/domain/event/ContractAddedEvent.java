package com.landy.core.rental.tenant.domain.event;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.BillingCycle;

/** 세입자 계약과 초기 청구·납부 정보가 생성되었음을 알리는 이벤트. */
public record ContractAddedEvent(
        Long tenantId, Long userId, Long propertyId, Long roomId, BillingCycle rentBillingCycle, Long rentPrice) {

    public static ContractAddedEvent from(Tenant tenant) {
        return new ContractAddedEvent(
                tenant.getTenantId(),
                tenant.getUserId(),
                tenant.getPropertyId(),
                tenant.getRoomId(),
                tenant.getRentBillingCycle(),
                tenant.getRentPrice());
    }
}
