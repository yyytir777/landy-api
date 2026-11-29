package com.landy.apis.rental.room.presentation.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.apis.rental.tenant.presentation.dto.LegacyRentBillingCycle;
import com.landy.usecases.rental.room.application.dto.RoomMemoTenantSnapshotResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/** 메모 작성 시점에 복사된 세입자 스냅샷. 임차인의 현재 상태가 아니라 작성 당시 값이다. */
public record RoomMemoTenantSnapshotHttpResponse(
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
        @Schema(deprecated = true) LegacyRentBillingCycle rentBillingCycle,
        ExternalBillingCycle rentChargeFrequency,
        LocalDate startDate,
        LocalDate endDate) {

    /** 작성 당시 null과 금액을 보존하고 두 주기 필드는 같은 값에서 파생한다. */
    public static RoomMemoTenantSnapshotHttpResponse from(RoomMemoTenantSnapshotResponse source) {
        if (source == null) {
            return null;
        }
        return new RoomMemoTenantSnapshotHttpResponse(
                source.tenantId(),
                source.name(),
                source.phone(),
                source.rentPrice(),
                source.maintenanceFee(),
                source.depositAmount(),
                source.paymentDay(),
                source.billingTiming(),
                LegacyRentBillingCycle.from(source.rentBillingCycle()),
                source.rentBillingCycle(),
                source.startDate(),
                source.endDate());
    }

    /** @deprecated rentChargeFrequency를 사용한다. */
    @Deprecated(forRemoval = true)
    public LegacyRentBillingCycle rentBillingCycle() {
        return rentBillingCycle;
    }
}
