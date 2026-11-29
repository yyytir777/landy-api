package com.landy.admin.domain.entity;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.billing.AdminBillingContractPeriod;
import com.landy.admin.domain.billing.AdminBillingTerms;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.domain.vo.AdminTenantContactPhone;
import com.landy.admin.global.entity.AdminBaseEntity;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 관리자가 조회·수정·삭제하고 계약서로 등록하는 tenants 행이다.
 *
 * <p>사용자 앱이 같은 행을 읽고 다시 계산하므로 계약 유형·주차·기간·금액·청구 주기 불변식은 사용자 경로와 같은 순서와 오류로
 * 지킨다. 행 잠금 뒤에만 바꾸고 바뀐 컬럼만 갱신한다. 같은 테이블을 매핑하는 core 엔티티와 테스트 H2 스키마(create-drop)를 함께
 * 만들고 운영은 스키마를 검증만 하므로 컬럼 정의(기본값 포함)는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminTenant")
@Table(name = "tenants")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminTenant extends AdminBaseEntity {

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
    private AdminContractType contractType;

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

    /** 계약 등록 시 확정되는 값이다. 귀속월별 계산에는 청구 정책 이력을 사용한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_timing", nullable = false, length = 32)
    private AdminBillingTiming billingTiming;

    /** 임대료 청구 주기다. 계약 등록 시 확정되며 이후 바뀌지 않는다. 관리비는 항상 월 주기다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "rent_billing_cycle", nullable = false, length = 16)
    private AdminRentChargeFrequency rentChargeFrequency;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "notify_enabled", nullable = false)
    private Boolean notifyEnabled;

    /** 세입자 본인에게 납부일 알림톡을 보낼지다. 건당 과금되는 외부 발송이므로 등록 기본값은 꺼짐이다. */
    @ColumnDefault("false")
    @Column(name = "due_alimtalk_enabled", nullable = false)
    private Boolean dueAlimtalkEnabled;

    /**
     * 계약서 등록이 만드는 새 계약이다. 기간·주기·금액 검증, 계약 유형 기본값(ROOM), 주차 판정, 금액·청구 기본값(관리비·보증금 0원,
     * 선불·월 주기), 알림 기본값(임대인 알림 켜짐, 납부일 알림톡 꺼짐)을 사용자 등록과 같은 순서로 적용한다.
     */
    @Builder
    private AdminTenant(
            final Long userId,
            final Long propertyId,
            final Long roomId,
            final String name,
            final String phone,
            final Long rentPrice,
            final Long maintenanceFee,
            final Long depositAmount,
            final Integer paymentDay,
            final AdminBillingTiming billingTiming,
            final AdminRentChargeFrequency rentChargeFrequency,
            final LocalDate startDate,
            final LocalDate endDate,
            final AdminContractType contractType,
            final Boolean parkingEnabled,
            final String vehicleNumber) {
        validateContractPeriod(startDate, endDate);
        validateOneTimeEndDate(rentChargeFrequency, endDate);
        validateBillingCycleTiming(rentChargeFrequency, billingTiming);
        AdminBillingTerms.validateAmounts(rentPrice, maintenanceFee);
        this.userId = userId;
        this.propertyId = propertyId;
        this.roomId = roomId;
        this.contractType = contractType != null ? contractType : AdminContractType.ROOM;
        this.parkingEnabled = isParkingContract();
        updateParking(parkingEnabled, vehicleNumber, false);
        this.name = name;
        this.phone = new AdminTenantContactPhone(phone).value();
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee != null ? maintenanceFee : 0L;
        this.depositAmount = depositAmount != null ? depositAmount : 0L;
        this.paymentDay = paymentDay;
        this.billingTiming = billingTiming != null ? billingTiming : AdminBillingTiming.PREPAID;
        this.rentChargeFrequency = rentChargeFrequency != null ? rentChargeFrequency : AdminRentChargeFrequency.MONTHLY;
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

    /** 호실 배정: roomNumber는 호실 이름으로 해석하고 엔티티는 논리 FK만 보관한다. */
    public void assignRoom(Long roomId) {
        this.roomId = roomId;
    }

    public boolean isParkingContract() {
        return contractType == AdminContractType.PARKING;
    }

    /** 번호 미등록과 주차 미이용을 구분한다. PATCH 생략은 유지, 체크 해제는 번호도 제거한다. */
    public void updateParking(Boolean enabled, String number, boolean clearNumber) {
        boolean targetEnabled = enabled != null ? enabled : Boolean.TRUE.equals(parkingEnabled);
        if (isParkingContract() && !targetEnabled
                || clearNumber && number != null
                || !targetEnabled && number != null
                || number != null && (number.isBlank() || number.length() > 32)) {
            throw AdminException.of(AdminErrorCode.TENANT_PARKING_INVALID);
        }
        this.parkingEnabled = targetEnabled;
        if (!targetEnabled || clearNumber) {
            this.vehicleNumber = null;
        } else if (number != null) {
            this.vehicleNumber = number;
        }
    }

    /** 등록한 계약 유형은 바꿀 수 없다. 생략하면 검사하지 않는다. */
    public void validateContractType(AdminContractType requestedType) {
        if (requestedType != null && requestedType != contractType) {
            throw AdminException.of(AdminErrorCode.TENANT_CONTRACT_TYPE_IMMUTABLE);
        }
    }

    /** 계약 기간 판정: 청구 정책 적용월 판단에서 재사용한다. */
    public boolean isInContract(LocalDate date) {
        return toBillingContractPeriod().contains(date);
    }

    public AdminBillingContractPeriod toBillingContractPeriod() {
        return new AdminBillingContractPeriod(startDate, endDate);
    }

    /**
     * 관리자 수정의 계약 필드를 반영한다. 관리자 수정은 종료일 삭제와 임대인 알림 설정 변경을 받지 않으므로 종료일은 전달한 경우에만
     * 바뀌고 알림 설정은 유지된다. null인 필드는 유지한다.
     */
    public void update(
            String name,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate) {
        LocalDate targetStartDate = startDate != null ? startDate : this.startDate;
        LocalDate targetEndDate = endDate != null ? endDate : this.endDate;
        validateContractDates(targetStartDate, targetEndDate);
        if (rentPrice != null || maintenanceFee != null) {
            AdminBillingTerms.validateAmounts(
                    rentPrice != null ? rentPrice : this.rentPrice,
                    maintenanceFee != null ? maintenanceFee : this.maintenanceFee);
        }
        String targetPhone = phone == null ? this.phone : new AdminTenantContactPhone(phone).value();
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
        if (endDate != null) {
            this.endDate = endDate;
        }
    }

    /** 병합된 날짜의 순수 불변식을 검증해 청구 이력 정정 검증보다 날짜 오류를 먼저 확정한다. */
    public void validateContractDates(LocalDate targetStartDate, LocalDate targetEndDate) {
        if (rentChargeFrequency == AdminRentChargeFrequency.ONE_TIME && !targetStartDate.equals(startDate)) {
            throw AdminException.of(AdminErrorCode.TENANT_ONE_TIME_START_DATE_IMMUTABLE);
        }
        validateContractPeriod(targetStartDate, targetEndDate);
        validateOneTimeEndDate(rentChargeFrequency, targetEndDate);
    }

    /** 일시납 총액이 담당하는 유한한 계약 기간을 보장한다. */
    private static void validateOneTimeEndDate(AdminRentChargeFrequency cycle, LocalDate endDate) {
        if (cycle == AdminRentChargeFrequency.ONE_TIME && endDate == null) {
            throw AdminException.of(AdminErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
        }
    }

    private static void validateContractPeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null && endDate.isBefore(startDate)) {
            throw AdminException.of(AdminErrorCode.TENANT_CONTRACT_DATE_INVALID);
        }
    }

    // 일시납은 계약 시작월에 한 번 선불로 청구한다.
    private static void validateBillingCycleTiming(
            AdminRentChargeFrequency rentChargeFrequency, AdminBillingTiming billingTiming) {
        if (rentChargeFrequency == AdminRentChargeFrequency.ONE_TIME && billingTiming == AdminBillingTiming.POSTPAID) {
            throw AdminException.of(AdminErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
        }
    }
}
