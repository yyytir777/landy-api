package com.landy.admin.implementation;

import java.time.LocalDate;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminUpdateTenantCommand;
import com.landy.admin.domain.entity.AdminRoom;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자 임차인 수정을 임차인 행 잠금으로 직렬화하고, 생략한 계약 유형과 주차 정보를 유지한다.
 *
 * <p>사용자 앱이 같은 계약을 읽고 다시 계산하므로 검증 순서·오류·호실 재배정·청구 정책 이력 변경은 사용자 경로의 소유자 수정과
 * 같다. 관리자 수정은 건물 이동·종료일 삭제·임대인 알림 설정 변경을 받지 않으므로 그 분기는 두지 않는다. 임차인 소유자는 바뀌지
 * 않으므로 소유자 일치 검사도 두지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AdminTenantUpdater {

    private static final LocalDate OPEN_ENDED_CONTRACT_END_DATE = LocalDate.of(9999, 12, 31);
    private static final String PARKING_ROOM_NUMBER = "주차";

    private final AdminTenantRepository adminTenantRepository;
    private final AdminPropertyRepository adminPropertyRepository;
    private final AdminRoomManager adminRoomManager;
    private final AdminRoomNameReader adminRoomNameReader;
    private final AdminTenantBillingPolicyManager adminTenantBillingPolicyManager;

    /**
     * 계약·호실·청구 조건을 함께 변경한다. 처리 순서와 오류 우선순위: 잠금(404) → 계약 유형(422) → 주차(422) → 호실 재배정과 기간
     * 중복(409) → 기간·금액 불변식(422) → 바뀐 금액·납부일의 정책 이력 반영 → 즉시 flush로 저장 무결성 확인.
     */
    @Transactional
    public void update(Long tenantId, AdminUpdateTenantCommand command) {
        AdminTenant tenant = load(tenantId);
        tenant.validateContractType(command.contractType());
        tenant.updateParking(
                command.parkingEnabled(), command.vehicleNumber(), Boolean.TRUE.equals(command.clearVehicleNumber()));

        LocalDate targetStartDate = command.startDate() != null ? command.startDate() : tenant.getStartDate();
        LocalDate targetEndDate = command.endDate() != null ? command.endDate() : tenant.getEndDate();
        Long targetRentPrice = command.rentPrice() != null ? command.rentPrice() : tenant.getRentPrice();
        Long targetMaintenanceFee =
                command.maintenanceFee() != null ? command.maintenanceFee() : tenant.getMaintenanceFee();
        Integer targetPaymentDay = command.paymentDay() != null ? command.paymentDay() : tenant.getPaymentDay();

        boolean billingPoliciesChanged = !Objects.equals(targetRentPrice, tenant.getRentPrice())
                || !Objects.equals(targetMaintenanceFee, tenant.getMaintenanceFee())
                || !Objects.equals(targetPaymentDay, tenant.getPaymentDay());
        boolean contractPeriodChanged = !Objects.equals(targetStartDate, tenant.getStartDate())
                || !Objects.equals(targetEndDate, tenant.getEndDate());

        // 등록 경로와 같은 건물 잠금으로 미승인 중복 검사를 직렬화한다.
        if (!tenant.isParkingContract() && (contractPeriodChanged || command.roomNumber() != null)) {
            adminPropertyRepository
                    .findActiveByPropertyIdForUpdate(tenant.getPropertyId())
                    .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND));
        }

        if (tenant.isParkingContract()) {
            // 월주차는 계약마다 전용 무기명 호실을 쓰므로 표시명 "주차" 외의 호실 지정은 거절하고 기간 중복은 검사하지 않는다.
            if (command.roomNumber() != null && !PARKING_ROOM_NUMBER.equals(command.roomNumber())) {
                throw AdminException.of(AdminErrorCode.TENANT_PARKING_INVALID);
            }
        } else if (command.roomNumber() != null) {
            // 같은 건물에서 호실 이름을 해석(없으면 생성)하고 옮길 호실의 기간 중복을 확인한다. 이전 호실은 공실로 남는다.
            AdminRoom room =
                    adminRoomManager.findOrCreateRoom(tenant.getUserId(), tenant.getPropertyId(), command.roomNumber());
            if (!command.allowContractOverlap()) {
                validateRoomAvailable(room.getRoomId(), targetStartDate, targetEndDate, tenantId);
            }
            tenant.assignRoom(room.getRoomId());
        } else {
            if (contractPeriodChanged && !command.allowContractOverlap()) {
                validateRoomAvailable(tenant.getRoomId(), targetStartDate, targetEndDate, tenantId);
            }
            // 호실 배정은 그대로 두지만 활성 계약의 호실이 없으면 내부 정합성 오류로 실패하는 사용자 경로와 같게 확인한다.
            adminRoomNameReader.resolve(tenant.getRoomId());
        }

        tenant.validateContractDates(targetStartDate, targetEndDate);
        adminTenantBillingPolicyManager.validateOneTimeChange(
                tenant, targetRentPrice, targetMaintenanceFee, targetPaymentDay, targetEndDate);
        boolean oneTimePolicy = tenant.getRentChargeFrequency() == AdminRentChargeFrequency.ONE_TIME;
        if (billingPoliciesChanged && oneTimePolicy) {
            adminTenantBillingPolicyManager.updateOneTimeBillingPolicy(
                    tenant, targetRentPrice, targetMaintenanceFee, targetPaymentDay, targetEndDate);
        }
        tenant.update(
                command.name(),
                command.phone(),
                command.rentPrice(),
                command.maintenanceFee(),
                command.depositAmount(),
                command.paymentDay(),
                command.startDate(),
                command.endDate());
        if (billingPoliciesChanged && !oneTimePolicy) {
            adminTenantBillingPolicyManager.updateBillingPolicy(
                    tenant, targetRentPrice, targetMaintenanceFee, targetPaymentDay);
        }
        flushTenantChanges();
    }

    /** 수정 대상 활성 임차인을 잠금 조회해 설정 변경·탈퇴 등 같은 행을 변경하는 작업과 오래된 상태를 덮어쓰지 않게 한다. */
    private AdminTenant load(Long tenantId) {
        return adminTenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.TENANT_NOT_FOUND));
    }

    /** 자기 계약을 제외한 기간 중복을 검사해 호실 이동이나 계약 기간 변경이 기존 계약과 겹치지 않게 한다. 종료일이 없으면 무기한이다. */
    private void validateRoomAvailable(Long roomId, LocalDate startDate, LocalDate endDate, Long tenantId) {
        LocalDate normalizedEndDate = endDate == null ? OPEN_ENDED_CONTRACT_END_DATE : endDate;
        if (!adminTenantRepository
                .findOverlappingTenantIdsExcluding(roomId, tenantId, startDate, normalizedEndDate)
                .isEmpty()) {
            throw AdminException.of(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        }
    }

    /** 수정 결과를 즉시 flush해 계약·청구 정책의 다른 저장 무결성 오류를 현재 트랜잭션에서 확인한다. */
    private void flushTenantChanges() {
        adminTenantRepository.flush();
    }
}
