package com.landy.core.rental.tenant.domain.entity;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.domain.vo.TenantContactPhone;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Entity
@Table(name = "tenants")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Tenant extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Column(name = "room_id", nullable = false)
    private Long roomId;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ROOM'")
    @Column(name = "contract_type", nullable = false, length = 32)
    private ContractType contractType;

    @ColumnDefault("false")
    @Column(name = "parking_enabled", nullable = false)
    private Boolean parkingEnabled;

    @Column(name = "vehicle_number", length = 32)
    private String vehicleNumber;

    @Column(name = "name", nullable = false)
    private String name;

    /** 휴대전화 또는 지역번호가 있는 계약 연락처. 발송 자격은 별도로 판정한다. */
    @Column(name = "phone", nullable = false)
    private String phone;

    @Column(name = "rent_price", nullable = false)
    private Long rentPrice;

    @Column(name = "maintenance_fee", nullable = false)
    private Long maintenanceFee;

    @Column(name = "deposit_amount", nullable = false)
    private Long depositAmount;

    @Column(name = "payment_day", nullable = false)
    private Integer paymentDay;

    /** 계약 등록 시 확정되는 값이다. 귀속월별 계산에는 TenantBillingPolicy 스냅샷을 사용한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_timing", nullable = false, length = 32)
    private BillingTiming billingTiming;

    /** 임대료 청구 주기다. 계약 등록 시 확정되며 이후 바뀌지 않는다. 관리비는 항상 월 주기다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "rent_billing_cycle", nullable = false, length = 16)
    private BillingCycle rentBillingCycle;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "notify_enabled", nullable = false)
    private Boolean notifyEnabled;

    /**
     * 세입자 본인에게 납부일 알림톡을 보낼지다. 임대인이 푸시를 받을지인 {@link #notifyEnabled}와 수신자도 기본값도
     * 다르다. 건당 과금되는 외부 발송이므로 기본값은 꺼짐이다.
     */
    @ColumnDefault("false")
    @Column(name = "due_alimtalk_enabled", nullable = false)
    private Boolean dueAlimtalkEnabled;

    @Builder
    private Tenant(
            final Long userId,
            final Long propertyId,
            final Long roomId,
            final String name,
            final String phone,
            final Long rentPrice,
            final Long maintenanceFee,
            final Long depositAmount,
            final Integer paymentDay,
            final BillingTiming billingTiming,
            final BillingCycle rentBillingCycle,
            final LocalDate startDate,
            final LocalDate endDate,
            final ContractType contractType,
            final Boolean parkingEnabled,
            final String vehicleNumber) {
        validateContractPeriod(startDate, endDate);
        validateBillingCycleTiming(rentBillingCycle, billingTiming);
        validateOneTimeEndDate(rentBillingCycle, endDate);
        BillingTerms.validateAmounts(rentPrice, maintenanceFee);
        this.userId = userId;
        this.propertyId = propertyId;
        this.roomId = roomId;
        this.contractType = contractType != null ? contractType : ContractType.ROOM;
        this.parkingEnabled = isParkingContract();
        updateParking(parkingEnabled, vehicleNumber, false);
        this.name = name;
        this.phone = new TenantContactPhone(phone).value();
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee != null ? maintenanceFee : 0L;
        this.depositAmount = depositAmount != null ? depositAmount : 0L;
        this.paymentDay = paymentDay;
        this.billingTiming = billingTiming != null ? billingTiming : BillingTiming.PREPAID;
        this.rentBillingCycle = rentBillingCycle != null ? rentBillingCycle : BillingCycle.MONTHLY;
        this.startDate = startDate;
        this.endDate = endDate;
        this.notifyEnabled = true;
        // 건당 과금되는 외부 발송이라 명시적으로 켠 경우에만 대상이 된다.
        this.dueAlimtalkEnabled = false;
    }

    public void updateNotifyEnabled(Boolean notifyEnabled) {
        this.notifyEnabled = notifyEnabled;
    }

    public void updateDueAlimtalkEnabled(Boolean dueAlimtalkEnabled) {
        this.dueAlimtalkEnabled = dueAlimtalkEnabled;
    }

    public boolean isDueAlimtalkEnabled() {
        return Boolean.TRUE.equals(this.dueAlimtalkEnabled);
    }

    public void moveToProperty(Long propertyId) {
        this.propertyId = propertyId;
    }

    /** 호실 배정: API의 roomNumber는 application 계층에서 호실 이름으로 해석하고 엔티티는 논리 FK만 보관한다. */
    public void assignRoom(Long roomId) {
        this.roomId = roomId;
    }

    public boolean isParkingContract() {
        return contractType == ContractType.PARKING;
    }

    /** 번호 미등록과 주차 미이용을 구분한다. PATCH 생략은 유지, 체크 해제는 번호도 제거한다. */
    public void updateParking(Boolean enabled, String number, boolean clearNumber) {
        boolean targetEnabled = enabled != null ? enabled : Boolean.TRUE.equals(parkingEnabled);
        if (isParkingContract() && !targetEnabled
                || clearNumber && number != null
                || !targetEnabled && number != null
                || number != null && (number.isBlank() || number.length() > 32)) {
            throw BusinessException.of(ErrorCode.TENANT_PARKING_INVALID);
        }
        this.parkingEnabled = targetEnabled;
        if (!targetEnabled || clearNumber) {
            this.vehicleNumber = null;
        } else if (number != null) {
            this.vehicleNumber = number;
        }
    }

    public void validateContractType(ContractType requestedType) {
        if (requestedType != null && requestedType != contractType) {
            throw BusinessException.of(ErrorCode.TENANT_CONTRACT_TYPE_IMMUTABLE);
        }
    }

    /** 임대료 회차의 앵커월(계약 시작월)이다. k번째 회차는 앵커월 + k×주기에 시작한다. */
    public YearMonth getBillingAnchorMonth() {
        BillingContractPeriod contractPeriod = toBillingContractPeriod();
        return contractPeriod.anchorMonth();
    }

    /** 계약 기간 판정: 알림 발동 조건 등에서 재사용하는 Tenant 도메인 규칙 */
    public boolean isInContract(LocalDate date) {
        BillingContractPeriod contractPeriod = toBillingContractPeriod();
        return contractPeriod.contains(date);
    }

    /** 종료일을 포함해 선택 월과 계약 기간이 하루라도 겹치는지 판정한다. */
    public boolean overlapsContractMonth(YearMonth month) {
        return !startDate.isAfter(month.atEndOfMonth()) && (endDate == null || !endDate.isBefore(month.atDay(1)));
    }

    public BillingContractPeriod toBillingContractPeriod() {
        return new BillingContractPeriod(startDate, endDate);
    }

    public boolean isNotifyEnabled() {
        return Boolean.TRUE.equals(this.notifyEnabled);
    }

    public void update(
            String name,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            boolean clearEndDate,
            Boolean notifyEnabled) {
        // 부분 수정 결과가 불변식(종료일 >= 시작일)을 지키는지 병합된 값으로 검증한다
        LocalDate targetStartDate = startDate != null ? startDate : this.startDate;
        LocalDate targetEndDate = clearEndDate ? null : endDate != null ? endDate : this.endDate;
        validateContractDates(targetStartDate, targetEndDate);
        if (rentPrice != null || maintenanceFee != null) {
            BillingTerms.validateAmounts(
                    rentPrice != null ? rentPrice : this.rentPrice,
                    maintenanceFee != null ? maintenanceFee : this.maintenanceFee);
        }
        String targetPhone = phone == null ? this.phone : new TenantContactPhone(phone).value();
        if (name != null) {
            this.name = name;
        }
        this.phone = targetPhone;
        if (rentPrice != null) {
            this.rentPrice = rentPrice;
        }
        if (maintenanceFee != null) {
            this.maintenanceFee = maintenanceFee;
        }
        if (depositAmount != null) {
            this.depositAmount = depositAmount;
        }
        if (paymentDay != null) {
            this.paymentDay = paymentDay;
        }
        if (startDate != null) {
            this.startDate = startDate;
        }
        if (clearEndDate) {
            this.endDate = null;
        } else if (endDate != null) {
            this.endDate = endDate;
        }
        if (notifyEnabled != null) {
            this.notifyEnabled = notifyEnabled;
        }
    }

    /** 정책을 바꾸기 전에 병합된 계약 날짜의 불변식을 같은 순서로 확인한다. */
    public void validateContractDates(LocalDate targetStartDate, LocalDate targetEndDate) {
        if (rentBillingCycle == BillingCycle.ONE_TIME && !Objects.equals(targetStartDate, startDate)) {
            throw BusinessException.of(ErrorCode.TENANT_ONE_TIME_START_DATE_IMMUTABLE);
        }
        validateContractPeriod(targetStartDate, targetEndDate);
        validateOneTimeEndDate(rentBillingCycle, targetEndDate);
    }

    private static void validateContractPeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw BusinessException.of(ErrorCode.TENANT_CONTRACT_DATE_INVALID);
        }
    }

    private static void validateOneTimeEndDate(BillingCycle billingCycle, LocalDate endDate) {
        if (billingCycle == BillingCycle.ONE_TIME && endDate == null) {
            throw BusinessException.of(ErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
        }
    }

    // DUE 알림의 당월·직전월 2후보 검사와 연 주기 due 계산이 모두 "연 주기는 선불"을 전제한다.
    private static void validateBillingCycleTiming(BillingCycle rentBillingCycle, BillingTiming billingTiming) {
        if (rentBillingCycle == BillingCycle.ONE_TIME && billingTiming == BillingTiming.POSTPAID) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
        }
    }
}
