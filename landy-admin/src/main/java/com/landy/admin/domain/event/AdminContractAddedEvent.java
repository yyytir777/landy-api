package com.landy.admin.domain.event;

import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.type.AdminRentChargeFrequency;

/**
 * 관리자가 계약서로 등록한 임차인 계약과 초기 청구·납부가 함께 저장되었음을 알린다. 커밋 뒤 분석 수집과 임대인 세입자 수 동기화가
 * 이 신호를 받는다. 사용자 경로의 등록 이벤트와 다른 타입이라 사용자 경로 리스너가 함께 반응하지 않는다.
 */
public record AdminContractAddedEvent(
        Long tenantId,
        Long userId,
        Long propertyId,
        Long roomId,
        AdminRentChargeFrequency rentChargeFrequency,
        Long rentPrice) {

    public static AdminContractAddedEvent from(AdminTenant tenant) {
        return new AdminContractAddedEvent(
                tenant.getTenantId(),
                tenant.getUserId(),
                tenant.getPropertyId(),
                tenant.getRoomId(),
                tenant.getRentChargeFrequency(),
                tenant.getRentPrice());
    }
}
