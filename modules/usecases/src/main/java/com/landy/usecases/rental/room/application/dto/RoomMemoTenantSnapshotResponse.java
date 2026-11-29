package com.landy.usecases.rental.room.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/** 메모 작성 시점에 복사된 세입자 스냅샷. 임차인의 현재 상태가 아니라 작성 당시 값이다. */
public record RoomMemoTenantSnapshotResponse(
        Long tenantId,
        String name,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        /**
         * 기존 메모 스냅샷 DTO에 추가된 작성 당시 청구 시점이다. PREPAID는 귀속월 당월,
         * POSTPAID는 귀속월 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         */
        ExternalBillingTiming billingTiming,
        /** 기존 메모 스냅샷 DTO에 추가된 작성 당시 임대료 청구 주기다. 컬럼 추가 전 메모는 null이다. */
        ExternalBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate) {

    public static RoomMemoTenantSnapshotResponse of(
            Long tenantId,
            String name,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            ExternalBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate) {
        return new RoomMemoTenantSnapshotResponse(
                tenantId,
                name,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle,
                startDate,
                endDate);
    }
}
