package com.landy.admin.implementation;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminTenantRegistrationCommand;
import com.landy.admin.domain.billing.AdminBillingTerms;
import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.domain.entity.AdminRoom;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.event.AdminContractAddedEvent;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.domain.vo.AdminTenantContactPhone;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자가 사용자 대신 임차인 계약을 등록한다. 계약서 검수의 등록 단계가 쓴다.
 *
 * <p>사용자 앱의 임차인 등록과 같은 행을 만들어야 사용자 화면의 계약·청구·미납이 같게 보인다. 입력 검증과 오류, 건물 잠금, 호실
 * 해석(월주차 전용 호실 생성), 기간 중복 검증, 임차인·최초 청구 정책·지난 회차 납부 이력 저장, 커밋 뒤 분석 수집 순서를 사용자
 * 경로와 같게 둔다. 사용자 경로와 같은 행이 되는지와 사용자 경로가 같게 읽는지는 core 데이터 계약 테스트가 지킨다.
 */
@Component
@RequiredArgsConstructor
public class AdminTenantRegistrar {

    private static final LocalDate OPEN_ENDED_CONTRACT_END_DATE = LocalDate.of(9999, 12, 31);

    private final AdminTenantRepository adminTenantRepository;
    private final AdminPropertyRepository adminPropertyRepository;
    private final AdminRoomManager adminRoomManager;
    private final AdminTenantBillingPolicyManager adminTenantBillingPolicyManager;
    private final AdminInitialPaymentHistoryWriter adminInitialPaymentHistoryWriter;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 입력을 검증하고 건물을 잠근 뒤 호실을 정해 임차인을 저장한다. 생성 시점의 청구 조건을 첫 정책으로 고정하고 지난 납부 회차를
     * 초기화한 다음, 전체 생성이 성공했을 때만 계약 등록을 한 번 알린다.
     */
    @Transactional
    public Long create(Long userId, AdminTenantRegistrationCommand command) {
        validateCommand(command);
        Long propertyId = resolveTargetProperty(userId, command.propertyId());
        // 호실 이름 문자열을 같은 건물의 호실로 해석한다(없으면 생성). 공실이던 호실이면 그 호실에 배정된다.
        AdminRoom room = command.contractType() == AdminContractType.PARKING
                ? adminRoomManager.createParkingRoom(userId, propertyId)
                : adminRoomManager.findOrCreateRoom(userId, propertyId, command.roomNumber());
        if (command.contractType() != AdminContractType.PARKING && !command.allowContractOverlap()) {
            validateRoomAvailable(room.getRoomId(), command.startDate(), command.endDate());
        }

        AdminTenant tenant = AdminTenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(room.getRoomId())
                .contractType(command.contractType())
                .parkingEnabled(command.parkingEnabled())
                .vehicleNumber(command.vehicleNumber())
                .name(command.name())
                .phone(command.phone())
                .rentPrice(command.rentPrice())
                .maintenanceFee(command.maintenanceFee())
                .depositAmount(command.depositAmount())
                .paymentDay(command.paymentDay())
                .billingTiming(command.billingTiming())
                .rentChargeFrequency(command.rentChargeFrequency())
                .startDate(command.startDate())
                .endDate(command.endDate())
                .build();
        if (command.notifyEnabled() != null) {
            tenant.updateNotifyEnabled(command.notifyEnabled());
        }
        if (command.dueAlimtalkEnabled() != null) {
            tenant.updateDueAlimtalkEnabled(command.dueAlimtalkEnabled());
        }
        saveTenant(tenant);
        adminTenantBillingPolicyManager.createInitialPolicy(tenant);
        adminInitialPaymentHistoryWriter.createInitialPaymentHistory(userId, tenant.getTenantId());
        applicationEventPublisher.publishEvent(AdminContractAddedEvent.from(tenant));
        return tenant.getTenantId();
    }

    /**
     * 주차 표현·연락처·금액·기간과 기간 일시납 선불 조건을 생성 전에 확인한다. 필수값 누락과 형식 위반은 요청 오류, 금액 상한·기간 역전·일시납
     * 후불은 각각의 업무 오류다.
     */
    private void validateCommand(AdminTenantRegistrationCommand command) {
        if (command == null
                || isBlank(command.name())
                || (command.contractType() == AdminContractType.PARKING
                        ? command.roomNumber() != null
                        : isBlank(command.roomNumber()))
                || command.roomNumber() != null && command.roomNumber().length() > 255
                || command.vehicleNumber() != null
                        && (command.vehicleNumber().isBlank()
                                || command.vehicleNumber().length() > 32)
                || command.contractType() == AdminContractType.PARKING && Boolean.FALSE.equals(command.parkingEnabled())
                || command.contractType() != AdminContractType.PARKING
                        && !Boolean.TRUE.equals(command.parkingEnabled())
                        && command.vehicleNumber() != null
                || !AdminTenantContactPhone.isValid(command.phone())
                || command.rentPrice() == null
                || command.rentPrice() < 0
                || command.maintenanceFee() != null && command.maintenanceFee() < 0
                || command.depositAmount() == null
                || command.depositAmount() < 0
                || command.paymentDay() == null
                || command.paymentDay() < 1
                || command.paymentDay() > 31
                || command.billingTiming() == null
                || command.startDate() == null) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
        AdminBillingTerms.validateAmounts(command.rentPrice(), command.maintenanceFee());
        if (command.endDate() != null && command.endDate().isBefore(command.startDate())) {
            throw AdminException.of(AdminErrorCode.TENANT_CONTRACT_DATE_INVALID);
        }
        // 일시납은 시작월에 한 번 선불로 청구한다. 관리자 입력도 DB CHECK와 같은 조합만 허용한다.
        if (command.rentChargeFrequency() == AdminRentChargeFrequency.ONE_TIME
                && command.billingTiming() == AdminBillingTiming.POSTPAID) {
            throw AdminException.of(AdminErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
        }
        if (command.rentChargeFrequency() == AdminRentChargeFrequency.ONE_TIME && command.endDate() == null) {
            throw AdminException.of(AdminErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
        }
    }

    /**
     * 등록할 건물을 정하고 잠근다. 건물을 생략하면 임대인의 가장 오래된 활성 건물이다. 건물 삭제와 같은 행 잠금으로 직렬화하고, 다른
     * 사용자의 건물이면 거절한다.
     */
    private Long resolveTargetProperty(Long userId, Long propertyId) {
        Long targetId = propertyId != null
                ? propertyId
                : adminPropertyRepository
                        .findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(userId)
                        .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND))
                        .getPropertyId();
        AdminProperty property = adminPropertyRepository
                .findActiveByPropertyIdForUpdate(targetId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw AdminException.of(AdminErrorCode.PROPERTY_FORBIDDEN);
        }
        return targetId;
    }

    /** 등록 기간과 겹치는 계약이 같은 호실에 있는지 확인해 정상 요청에서 중복 계약을 미리 거부한다. 종료일이 없으면 무기한이다. */
    private void validateRoomAvailable(Long roomId, LocalDate startDate, LocalDate endDate) {
        LocalDate normalizedEndDate = endDate == null ? OPEN_ENDED_CONTRACT_END_DATE : endDate;
        List<Long> overlaps = adminTenantRepository.findOverlappingTenantIds(roomId, startDate, normalizedEndDate);
        if (!overlaps.isEmpty()) {
            throw AdminException.of(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        }
    }

    /** 등록을 즉시 flush해 다른 저장 무결성 오류가 있으면 초기 청구와 이벤트를 만들기 전에 실패한다. */
    private void saveTenant(AdminTenant tenant) {
        adminTenantRepository.save(tenant);
        adminTenantRepository.flush();
    }

    /** 누락된 문자열과 공백뿐인 문자열을 같은 필수값 위반으로 판단한다. */
    private boolean isBlank(String value) {
        return Objects.toString(value, "").isBlank();
    }
}
