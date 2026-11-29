package com.landy.core.rental.room.implementation;

import java.time.LocalDate;

import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.domain.entity.RoomMemo;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.TenantContractStatus;
import com.landy.core.rental.tenant.implementation.TenantContractMapper;
import com.landy.usecases.rental.room.application.dto.RoomCurrentTenantResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoTenantSnapshotResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

public final class RoomResponseMapper {

    private RoomResponseMapper() {}

    public static RoomResponse toRoomResponse(Room room, Tenant currentTenant) {
        RoomCurrentTenantResponse currentTenantResponse =
                currentTenant == null ? null : toRoomCurrentTenantResponse(currentTenant);
        return RoomResponse.of(
                room.getRoomId(),
                room.getPropertyId(),
                room.getDisplayName(),
                currentTenantResponse,
                room.isParkingRoom());
    }

    public static RoomMemoResponse toRoomMemoResponse(RoomMemo memo) {
        RoomMemoTenantSnapshotResponse tenantSnapshot = toRoomMemoTenantSnapshotResponse(memo);
        return RoomMemoResponse.of(
                memo.getRoomMemoId(),
                memo.getContent(),
                memo.getPinnedAt(),
                memo.getCreatedAt(),
                memo.getUpdatedAt(),
                tenantSnapshot);
    }

    public static RoomTenantResponse toRoomTenantResponse(
            Tenant tenant, String roomNumber, LocalDate asOfDate, String billingPolicyEffectiveFromMonth) {
        ExternalBillingTiming billingTiming = TenantContractMapper.toContract(tenant.getBillingTiming());
        ExternalBillingCycle rentBillingCycle = TenantContractMapper.toContract(tenant.getRentBillingCycle());
        TenantContractStatus effectiveStatus =
                TenantContractStatus.from(tenant.getStartDate(), tenant.getEndDate(), asOfDate);
        ExternalTenantContractStatus contractStatus = TenantContractMapper.toContract(effectiveStatus);
        ExternalContractType contractType = TenantContractMapper.toContract(tenant.getContractType());
        return RoomTenantResponse.of(
                tenant.getTenantId(),
                tenant.getPropertyId(),
                tenant.getRoomId(),
                tenant.getName(),
                roomNumber,
                tenant.getPhone(),
                tenant.getRentPrice(),
                tenant.getMaintenanceFee(),
                tenant.getDepositAmount(),
                tenant.getPaymentDay(),
                billingTiming,
                rentBillingCycle,
                tenant.getStartDate(),
                tenant.getEndDate(),
                tenant.getNotifyEnabled(),
                billingPolicyEffectiveFromMonth,
                contractStatus,
                contractType,
                tenant.getParkingEnabled(),
                tenant.getVehicleNumber());
    }

    public static RoomMemoTenantSnapshotResponse toRoomMemoTenantSnapshotResponse(RoomMemo memo) {
        if (memo.getTenantId() == null) {
            return null;
        }
        ExternalBillingTiming billingTiming = TenantContractMapper.toContract(memo.getBillingTiming());
        ExternalBillingCycle rentBillingCycle = TenantContractMapper.toContract(memo.getRentBillingCycle());
        return RoomMemoTenantSnapshotResponse.of(
                memo.getTenantId(),
                memo.getTenantName(),
                memo.getTenantPhone(),
                memo.getRentPrice(),
                memo.getMaintenanceFee(),
                memo.getDepositAmount(),
                memo.getPaymentDay(),
                billingTiming,
                rentBillingCycle,
                memo.getContractStartDate(),
                memo.getContractEndDate());
    }

    public static RoomCurrentTenantResponse toRoomCurrentTenantResponse(Tenant tenant) {
        ExternalContractType contractType = TenantContractMapper.toContract(tenant.getContractType());
        return RoomCurrentTenantResponse.of(
                tenant.getTenantId(), tenant.getName(), tenant.getStartDate(), tenant.getEndDate(), contractType);
    }
}
