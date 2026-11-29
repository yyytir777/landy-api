package com.landy.core.fixture;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** 계약 유형·주차·알림톡 설정과 무관한 테스트가 일반 호실 계약 필드만 지정해 command를 만들게 한다. */
public final class TenantCommandFixture {

    private TenantCommandFixture() {}

    /** 계약 유형·주차 입력을 생략한 사용자 PATCH command다. */
    public static UpdateTenantCommand update(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            boolean clearEndDate,
            Boolean notifyEnabled,
            Long propertyId) {
        return new UpdateTenantCommand(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                startDate,
                endDate,
                clearEndDate,
                notifyEnabled,
                propertyId,
                null,
                null,
                null,
                null);
    }

    /** 주차·알림톡 입력 없이 일반 호실 계약을 등록하는 command다. */
    public static CreateTenantCommand create(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            ExternalBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            Long propertyId) {
        return new CreateTenantCommand(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle,
                startDate,
                endDate,
                notifyEnabled,
                propertyId,
                ExternalContractType.ROOM,
                null,
                null,
                null);
    }
}
