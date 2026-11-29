package com.landy.contractocr.application.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;

/**
 * 관리자 검수 입력과 OCR 분석 결과가 공유하는 임차인 등록 후보 값이다.
 *
 * <p>S3 draft JSON·분석 결과·등록 영수증 payload 해시와 관리자 응답이 이 값을 직렬화한다. 사용자 경로(core)와 배포된 Lambda가
 * 같은 JSON을 읽고 쓰므로 구성 요소의 이름·순서·포함 규칙·검증 제약을 공개 계약(usecases {@code ContractDraftValues})과 글자까지
 * 같게 둔다. 앞의 11개 값은 null도 기록하고, 계약 유형·주차 여부·차량번호는 null이면 빼서 기존 등록 영수증의 payload 해시를
 * 유지한다. {@code get}·{@code is} 접근자를 추가하면 JSON 키가 늘어나므로 두지 않는다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ContractOcrDraftValues(
        @Size(min = 1, max = 100) String name,
        @Size(min = 1, max = 255) String roomNumber,
        @Size(min = 1, max = 20) String phone,
        @PositiveOrZero @Max(100_000_000_000L) Long rentPrice,
        @PositiveOrZero @Max(100_000_000_000L) Long maintenanceFee,
        @PositiveOrZero @Max(100_000_000_000L) Long depositAmount,
        @Min(1) @Max(31) Integer paymentDay,
        /**
         * 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         * null은 구버전 요청·초안에서 필드가 빠졌다는 뜻이며 draft 저장 시 기존 artifact 값을 상속하고 최종 등록 시에만
         * PREPAID로 해석한다.
         */
        ContractOcrBillingTiming billingTiming,
        /** 임대료 청구 주기다. null 처리 규칙은 billingTiming과 같다. 최종 등록 시에만 MONTHLY로 해석한다. */
        ContractOcrBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate,
        // 누락 필드는 직렬화하지 않아 기존 등록 영수증의 payload hash를 유지한다.
        @JsonInclude(JsonInclude.Include.NON_NULL) ContractOcrContractType contractType,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean parkingEnabled,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*")
        String vehicleNumber) {

    /** 계약 유형·주차 정보를 모르는 이전 초안과 같이 그 세 값을 누락 상태로 둔다. */
    public ContractOcrDraftValues(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ContractOcrBillingTiming billingTiming,
            ContractOcrBillingCycle rentBillingCycle,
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

    public ContractOcrContractType resolvedContractType() {
        return contractType != null ? contractType : ContractOcrContractType.ROOM;
    }

    public boolean resolvedParkingEnabled() {
        return parkingEnabled != null ? parkingEnabled : resolvedContractType() == ContractOcrContractType.PARKING;
    }

    /** 구버전 artifact까지 실제 임차인으로 등록하는 최종 경계에서는 누락값을 기존 방식인 선불로 해석한다. */
    public ContractOcrBillingTiming resolvedBillingTiming() {
        return billingTiming != null ? billingTiming : ContractOcrBillingTiming.PREPAID;
    }

    /** 최종 등록 경계에서 누락된 청구 주기는 기존 방식인 월 주기로 해석한다. */
    public ContractOcrBillingCycle resolvedRentBillingCycle() {
        return rentBillingCycle != null ? rentBillingCycle : ContractOcrBillingCycle.MONTHLY;
    }

    public boolean hasMissingRegistrationFields() {
        return billingTiming == null || rentBillingCycle == null || contractType == null || parkingEnabled == null;
    }

    /**
     * 구버전 요청의 누락된 청구 조건·계약 유형·주차 정보는 저장 artifact에서 상속한다. 새 클라이언트가 유형이나 주차 여부를
     * 명시하면 차량번호 null은 명시적 비우기로 처리한다. artifact도 구버전이면 선불·월세·주거·주차 미이용으로 해석한다.
     */
    public ContractOcrDraftValues inheritMissingRegistrationFieldsFrom(ContractOcrDraftValues currentValues) {
        if (!hasMissingRegistrationFields()) {
            return this;
        }
        ContractOcrBillingTiming inheritedTiming = billingTiming != null
                ? billingTiming
                : currentValues != null ? currentValues.resolvedBillingTiming() : ContractOcrBillingTiming.PREPAID;
        ContractOcrBillingCycle inheritedCycle = rentBillingCycle != null
                ? rentBillingCycle
                : currentValues != null ? currentValues.resolvedRentBillingCycle() : ContractOcrBillingCycle.MONTHLY;
        ContractOcrContractType inheritedType = contractType != null
                ? contractType
                : currentValues != null ? currentValues.resolvedContractType() : ContractOcrContractType.ROOM;
        boolean inheritedParking = parkingEnabled != null
                ? parkingEnabled
                : currentValues != null && currentValues.resolvedContractType() == inheritedType
                        ? currentValues.resolvedParkingEnabled()
                        : inheritedType == ContractOcrContractType.PARKING;
        String inheritedVehicle =
                contractType == null && parkingEnabled == null && vehicleNumber == null && currentValues != null
                        ? currentValues.vehicleNumber()
                        : vehicleNumber;
        return new ContractOcrDraftValues(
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
