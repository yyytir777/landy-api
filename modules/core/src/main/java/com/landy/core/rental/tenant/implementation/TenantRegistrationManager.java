package com.landy.core.rental.tenant.implementation;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.payment.implementation.PaymentManager;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.domain.vo.TenantContactPhone;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;

/**
 * 모든 임차인 생성 경로가 공유하는 소유권·호실·billing/payment 생성 경계다.
 * 초기 청구 정책과 납부 이력까지 완성된 계약 등록만 이벤트로 알리고, 외부 부수효과는 커밋 후 리스너에 맡긴다.
 */
@Component
@RequiredArgsConstructor
public class TenantRegistrationManager {

    private static final LocalDate OPEN_ENDED_CONTRACT_END_DATE = LocalDate.of(9999, 12, 31);

    private final TenantRepository tenantRepository;
    private final PropertyRepository propertyRepository;
    private final RoomManager roomManager;
    private final PaymentManager paymentManager;
    private final TenantBillingPolicyManager tenantBillingPolicyManager;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 공개 API와 OCR 등록에 같은 검증·초기화 정책을 적용하고, 전체 생성이 성공하면 계약 등록 이벤트를 한 번 발행한다.
     */
    @Transactional
    public Long create(Long userId, CreateTenantCommand command) {
        validateCommand(command);
        Long propertyId = resolveTargetProperty(userId, command.propertyId(), true);
        // 기존 클라이언트는 호실 이름 문자열만 보내므로 서버가 호실로 해석한다(없으면 생성). 공실이던 호실이면 그 호실에 배정된다.
        Room room = TenantContractMapper.toDomain(command.contractType()) == ContractType.PARKING
                ? roomManager.createParkingRoom(userId, propertyId)
                : roomManager.findOrCreateRoom(userId, propertyId, command.roomNumber());
        if (TenantContractMapper.toDomain(command.contractType()) != ContractType.PARKING
                && !command.allowContractOverlap()) {
            validateRoomAvailable(room.getRoomId(), command.startDate(), command.endDate());
        }

        Tenant tenant = Tenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(room.getRoomId())
                .contractType(TenantContractMapper.toDomain(command.contractType()))
                .parkingEnabled(command.parkingEnabled())
                .vehicleNumber(command.vehicleNumber())
                .name(command.name())
                .phone(command.phone())
                .rentPrice(command.rentPrice())
                .maintenanceFee(command.maintenanceFee())
                .depositAmount(command.depositAmount())
                .paymentDay(command.paymentDay())
                .billingTiming(TenantContractMapper.toDomain(command.billingTiming()))
                .rentBillingCycle(TenantContractMapper.toDomain(command.rentBillingCycle()))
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
        // 임차인 생성 시점의 청구 조건을 첫 정책으로 고정한 뒤, 지난 납부 회차를 초기화한다.
        tenantBillingPolicyManager.createInitialPolicy(tenant);
        paymentManager.createInitialPaymentHistory(userId, tenant.getTenantId());
        ContractAddedEvent contractAddedEvent = ContractAddedEvent.from(tenant);
        applicationEventPublisher.publishEvent(contractAddedEvent);
        return tenant.getTenantId();
    }

    /** 사용자 API와 계약서 검수에서 공통으로 사용할 계약 입력 규칙을 검증한다. 주차 표현·연락처·금액·기간과 연세 선불 조건을 생성 전에 확인한다. */
    private void validateCommand(CreateTenantCommand command) {
        if (command == null
                || isBlank(command.name())
                || (TenantContractMapper.toDomain(command.contractType()) == ContractType.PARKING
                        ? command.roomNumber() != null
                        : isBlank(command.roomNumber()))
                || command.roomNumber() != null && command.roomNumber().length() > 255
                || command.vehicleNumber() != null
                        && (command.vehicleNumber().isBlank()
                                || command.vehicleNumber().length() > 32)
                || TenantContractMapper.toDomain(command.contractType()) == ContractType.PARKING
                        && Boolean.FALSE.equals(command.parkingEnabled())
                || TenantContractMapper.toDomain(command.contractType()) != ContractType.PARKING
                        && !Boolean.TRUE.equals(command.parkingEnabled())
                        && command.vehicleNumber() != null
                || !TenantContactPhone.isValid(command.phone())
                || command.rentPrice() == null
                || command.rentPrice() < 0
                || command.maintenanceFee() != null && command.maintenanceFee() < 0
                || command.depositAmount() == null
                || command.depositAmount() < 0
                || command.paymentDay() == null
                || command.paymentDay() < 1
                || command.paymentDay() > 31
                || TenantContractMapper.toDomain(command.billingTiming()) == null
                || command.startDate() == null) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
        // OCR 검수의 사전 검증도 실제 생성과 같은 합계 상한을 적용한다.
        BillingTerms.validateAmounts(command.rentPrice(), command.maintenanceFee());
        if (command.endDate() != null && command.endDate().isBefore(command.startDate())) {
            throw BusinessException.of(ErrorCode.TENANT_CONTRACT_DATE_INVALID);
        }
        // DUE 알림의 당월·직전월 2후보 검사와 연 주기 due 계산이 "연 주기는 선불"을 전제한다. DB CHECK와 이중 방어다.
        if (TenantContractMapper.toDomain(command.rentBillingCycle()) == BillingCycle.ONE_TIME
                && TenantContractMapper.toDomain(command.billingTiming()) == BillingTiming.POSTPAID) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
        }
        if (TenantContractMapper.toDomain(command.rentBillingCycle()) == BillingCycle.ONE_TIME
                && command.endDate() == null) {
            throw BusinessException.of(ErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
        }
    }

    /** 모든 계약 유형이 같은 건물 소유권·삭제 경합 규칙을 적용한다. */
    private Long resolveTargetProperty(Long userId, Long propertyId, boolean lock) {
        Long targetId = propertyId != null
                ? propertyId
                : propertyRepository
                        .findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(userId)
                        .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND))
                        .getPropertyId();
        Property property = (lock
                        ? propertyRepository.findActiveByPropertyIdForUpdate(targetId)
                        : propertyRepository.findByPropertyIdAndDeletedAtIsNull(targetId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
        return targetId;
    }

    /** 등록 기간과 겹치는 계약이 같은 호실에 있는지 확인해 정상 요청에서 중복 계약을 미리 거부한다. */
    private void validateRoomAvailable(Long roomId, LocalDate startDate, LocalDate endDate) {
        LocalDate normalizedEndDate = endDate == null ? OPEN_ENDED_CONTRACT_END_DATE : endDate;
        List<Long> overlaps = tenantRepository.findOverlappingTenantIds(roomId, startDate, normalizedEndDate);
        if (!overlaps.isEmpty()) {
            throw BusinessException.of(ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        }
    }

    /** 등록을 즉시 flush해 다른 저장 무결성 오류가 있으면 초기 청구와 이벤트를 만들기 전에 실패한다. */
    private void saveTenant(Tenant tenant) {
        tenantRepository.save(tenant);
        tenantRepository.flush();
    }

    /** 누락된 문자열과 공백뿐인 문자열을 같은 필수값 위반으로 판단해 등록 입력 검증을 일관되게 한다. */
    private boolean isBlank(String value) {
        return Objects.toString(value, "").isBlank();
    }
}
