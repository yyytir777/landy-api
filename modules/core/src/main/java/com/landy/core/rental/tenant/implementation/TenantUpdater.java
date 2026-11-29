package com.landy.core.rental.tenant.implementation;

import java.time.LocalDate;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;

/** 소유자의 부분 수정을 임차인 행 잠금으로 직렬화하고, 생략된 계약 유형과 주차 정보를 유지한다. */
@Component
@RequiredArgsConstructor
public class TenantUpdater {

    private static final LocalDate OPEN_ENDED_CONTRACT_END_DATE = LocalDate.of(9999, 12, 31);

    private final TenantRepository tenantRepository;
    private final PropertyRepository propertyRepository;
    private final RoomManager roomManager;
    private final RoomNameResolver roomNameResolver;
    private final TenantBillingPolicyManager tenantBillingPolicyManager;

    /** 소유자 권한과 PATCH 의미를 유지하며 계약·호실·청구 조건을 함께 변경한다. 기간 중복을 검증하고 변경된 청구 조건은 정책 이력에도 반영한다. */
    @Transactional
    public Result update(Long userId, Long tenantId, UpdateTenantCommand command) {
        Tenant tenant = load(tenantId);
        assertOwner(userId, tenant);
        tenant.validateContractType(TenantContractMapper.toDomain(command.contractType()));
        tenant.updateParking(
                command.parkingEnabled(), command.vehicleNumber(), Boolean.TRUE.equals(command.clearVehicleNumber()));

        LocalDate targetStartDate = command.startDate() != null ? command.startDate() : tenant.getStartDate();
        LocalDate targetEndDate =
                command.clearEndDate() ? null : command.endDate() != null ? command.endDate() : tenant.getEndDate();
        Long targetRentPrice = command.rentPrice() != null ? command.rentPrice() : tenant.getRentPrice();
        Long targetMaintenanceFee =
                command.maintenanceFee() != null ? command.maintenanceFee() : tenant.getMaintenanceFee();
        Integer targetPaymentDay = command.paymentDay() != null ? command.paymentDay() : tenant.getPaymentDay();

        boolean billingPoliciesChanged = !Objects.equals(targetRentPrice, tenant.getRentPrice())
                || !Objects.equals(targetMaintenanceFee, tenant.getMaintenanceFee())
                || !Objects.equals(targetPaymentDay, tenant.getPaymentDay());
        boolean contractPeriodChanged = !Objects.equals(targetStartDate, tenant.getStartDate())
                || !Objects.equals(targetEndDate, tenant.getEndDate());
        boolean roomAssignmentChanged = command.propertyId() != null || command.roomNumber() != null;

        // 생성 경로와 같은 건물 잠금으로 미승인 중복 검사의 조회·수정을 직렬화한다.
        if (!tenant.isParkingContract() && (contractPeriodChanged || roomAssignmentChanged)) {
            Long targetPropertyId = command.propertyId() != null ? command.propertyId() : tenant.getPropertyId();
            Property targetProperty = propertyRepository
                    .findActiveByPropertyIdForUpdate(targetPropertyId)
                    .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
            if (!Objects.equals(targetProperty.getUserId(), userId)) {
                throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
            }
        }

        String roomName;
        if (tenant.isParkingContract()) {
            if (command.roomNumber() != null && !"주차".equals(command.roomNumber())) {
                throw BusinessException.of(ErrorCode.TENANT_PARKING_INVALID);
            }
            if (command.propertyId() != null && !Objects.equals(command.propertyId(), tenant.getPropertyId())) {
                Property property = propertyRepository
                        .findActiveByPropertyIdForUpdate(command.propertyId())
                        .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
                if (!Objects.equals(property.getUserId(), tenant.getUserId())) {
                    throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
                }
                roomManager.moveParkingRoom(tenant.getUserId(), tenant.getRoomId(), property.getPropertyId());
                tenant.moveToProperty(property.getPropertyId());
            }
            roomName = "주차";
        } else if (roomAssignmentChanged) {
            Long targetPropertyId = command.propertyId() != null ? command.propertyId() : tenant.getPropertyId();
            String targetRoomNumber =
                    command.roomNumber() != null ? command.roomNumber() : roomNameResolver.resolve(tenant.getRoomId());
            Room room = roomManager.findOrCreateRoom(tenant.getUserId(), targetPropertyId, targetRoomNumber);
            if (!command.allowContractOverlap()) {
                validateRoomAvailable(room.getRoomId(), targetStartDate, targetEndDate, tenantId);
            }

            tenant.moveToProperty(targetPropertyId);
            tenant.assignRoom(room.getRoomId());
            roomName = room.getName();
        } else {
            if (contractPeriodChanged && !command.allowContractOverlap()) {
                validateRoomAvailable(tenant.getRoomId(), targetStartDate, targetEndDate, tenantId);
            }
            // 호실 배정은 건드리지 않고, 응답에 필요한 현재 호실명만 조회한다.
            roomName = roomNameResolver.resolve(tenant.getRoomId());
        }

        boolean oneTime = tenant.getRentBillingCycle() == BillingCycle.ONE_TIME;
        if (oneTime) {
            tenant.validateContractDates(targetStartDate, targetEndDate);
            tenantBillingPolicyManager.validateContractPeriodChange(tenant, targetEndDate);
            if (billingPoliciesChanged) {
                tenantBillingPolicyManager.updateBillingPolicy(
                        tenant, targetRentPrice, targetMaintenanceFee, targetPaymentDay, targetEndDate);
            }
        }
        tenant.update(
                command.name(),
                command.phone(),
                command.rentPrice(),
                command.maintenanceFee(),
                command.depositAmount(),
                command.paymentDay(),
                command.startDate(),
                command.endDate(),
                command.clearEndDate(),
                command.notifyEnabled());
        if (billingPoliciesChanged && !oneTime) {
            tenantBillingPolicyManager.updateBillingPolicy(
                    tenant, targetRentPrice, targetMaintenanceFee, targetPaymentDay);
        }
        flushTenantChanges();
        return new Result(tenant, roomName);
    }

    /** 수정 대상 활성 임차인을 잠금 조회해 설정 변경·탈퇴 등 같은 행을 변경하는 작업과 오래된 상태를 덮어쓰지 않게 한다. */
    private Tenant load(Long tenantId) {
        return tenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
    }

    /** 잠금 조회한 임차인이 요청 소유자의 계약인지 확인해 타인 계약을 변경하지 않게 한다. */
    private void assertOwner(Long userId, Tenant tenant) {
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
    }

    /** 자기 계약을 제외한 기간 중복을 검사해 호실 이동이나 계약 기간 변경이 기존 계약과 겹치지 않게 한다. */
    private void validateRoomAvailable(Long roomId, LocalDate startDate, LocalDate endDate, Long tenantId) {
        LocalDate normalizedEndDate = endDate == null ? OPEN_ENDED_CONTRACT_END_DATE : endDate;
        if (!tenantRepository
                .findOverlappingTenantIdsExcluding(roomId, tenantId, startDate, normalizedEndDate)
                .isEmpty()) {
            throw BusinessException.of(ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        }
    }

    /** 수정 결과를 즉시 flush해 계약·청구 정책의 다른 저장 무결성 오류를 현재 트랜잭션에서 확인한다. */
    private void flushTenantChanges() {
        tenantRepository.flush();
    }

    public record Result(Tenant tenant, String roomName) {}
}
