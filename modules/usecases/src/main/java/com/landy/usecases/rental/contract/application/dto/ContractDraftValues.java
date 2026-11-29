package com.landy.usecases.rental.contract.application.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * 관리자 검수 입력과 기존 분석 결과가 공유하는 임차인 등록 후보 값이다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ContractDraftValues(
        @Size(min = 1, max = 100) String name,
        @Size(min = 1, max = 255) String roomNumber,
        @Size(min = 1, max = 20) String phone,
        @PositiveOrZero @Max(100_000_000_000L) Long rentPrice,
        @PositiveOrZero @Max(100_000_000_000L) Long maintenanceFee,
        @PositiveOrZero @Max(100_000_000_000L) Long depositAmount,
        @Min(1) @Max(31) Integer paymentDay,
        /**
         * 기존 OCR draft DTO에 추가된 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월
         * 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다. null은 구버전 요청에서 필드가
         * 누락됐다는 뜻이며, draft 저장 시 기존 artifact 값을 상속하고 최종 등록 시에만 PREPAID로
         * 기본 해석한다. 따라서 명시한 PREPAID와 누락을 구분할 수 있다.
         */
        ExternalBillingTiming billingTiming,
        /**
         * 기존 OCR draft DTO에 추가된 임대료 청구 주기다. null 처리 규칙은 billingTiming과 같다.
         * draft 저장 시 기존 artifact 값을 상속하고 최종 등록 시에만 MONTHLY로 기본 해석한다.
         */
        ExternalBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate,
        // 누락 필드는 직렬화하지 않아 기존 등록 영수증의 payload hash를 유지한다.
        @JsonInclude(JsonInclude.Include.NON_NULL) ExternalContractType contractType,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean parkingEnabled,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*")
        String vehicleNumber) {

    /** 새 계약 필드를 알지 못하는 기존 호출부는 누락 상태를 유지한다. */
    public ContractDraftValues(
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
            LocalDate endDate) {
        this(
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
                null,
                null,
                null);
    }

    public ExternalContractType resolvedContractType() {
        return contractType != null ? contractType : ExternalContractType.ROOM;
    }

    public boolean resolvedParkingEnabled() {
        return parkingEnabled != null ? parkingEnabled : resolvedContractType() == ExternalContractType.PARKING;
    }

    /** 구버전 artifact까지 실제 Tenant로 등록하는 최종 경계에서는 누락값을 기존 방식인 선불로 해석한다. */
    public ExternalBillingTiming resolvedBillingTiming() {
        return billingTiming != null ? billingTiming : ExternalBillingTiming.PREPAID;
    }

    /** 최종 등록 경계에서 누락된 청구 주기는 기존 방식인 월 주기로 해석한다. */
    public ExternalBillingCycle resolvedRentBillingCycle() {
        return rentBillingCycle != null ? rentBillingCycle : ExternalBillingCycle.MONTHLY;
    }

    public boolean hasMissingRegistrationFields() {
        return billingTiming == null || rentBillingCycle == null || contractType == null || parkingEnabled == null;
    }

    /**
     * 구버전 요청의 누락된 청구 조건·계약 유형·주차 정보는 저장 artifact에서 상속한다.
     * 새 클라이언트가 유형이나 주차 여부를 명시하면 차량번호 null은 명시적 비우기로 처리한다.
     * artifact도 구버전이면 선불·월세·주거·주차 미이용으로 해석한다.
     */
    public ContractDraftValues inheritMissingRegistrationFieldsFrom(ContractDraftValues currentValues) {
        if (!hasMissingRegistrationFields()) {
            return this;
        }
        ExternalBillingTiming inheritedTiming = billingTiming != null
                ? billingTiming
                : currentValues != null ? currentValues.resolvedBillingTiming() : ExternalBillingTiming.PREPAID;
        ExternalBillingCycle inheritedCycle = rentBillingCycle != null
                ? rentBillingCycle
                : currentValues != null ? currentValues.resolvedRentBillingCycle() : ExternalBillingCycle.MONTHLY;
        ExternalContractType inheritedType = contractType != null
                ? contractType
                : currentValues != null ? currentValues.resolvedContractType() : ExternalContractType.ROOM;
        boolean inheritedParking = parkingEnabled != null
                ? parkingEnabled
                : currentValues != null && currentValues.resolvedContractType() == inheritedType
                        ? currentValues.resolvedParkingEnabled()
                        : inheritedType == ExternalContractType.PARKING;
        String inheritedVehicle =
                contractType == null && parkingEnabled == null && vehicleNumber == null && currentValues != null
                        ? currentValues.vehicleNumber()
                        : vehicleNumber;
        return new ContractDraftValues(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                inheritedTiming,
                inheritedCycle,
                startDate,
                endDate,
                inheritedType,
                inheritedParking,
                inheritedVehicle);
    }

    public boolean hasInvalidContractPeriod() {
        return startDate != null && endDate != null && endDate.isBefore(startDate);
    }
}
