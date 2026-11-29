package com.landy.apis.rental.contract.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.apis.rental.tenant.presentation.dto.LegacyRentBillingCycle;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * 같은 계약서 HTTP 경로에서 신구 앱의 청구 주기 필드를 수락하고 저장 계약과 분리한다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ContractDraftHttpValues(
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
        @Schema(deprecated = true) LegacyRentBillingCycle rentBillingCycle,
        ExternalBillingCycle rentChargeFrequency,
        LocalDate startDate,
        LocalDate endDate,
        // 구 응답과 같은 선택 필드의 생략 규칙이며 저장용 JSON과 해시는 이 HTTP DTO를 사용하지 않는다.
        @JsonInclude(JsonInclude.Include.NON_NULL) ExternalContractType contractType,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean parkingEnabled,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*")
        String vehicleNumber) {

    /** 충돌하는 신구 입력을 기본값이나 상속으로 숨기지 않는다. */
    @JsonIgnore
    @AssertTrue(message = "rentChargeFrequency와 rentBillingCycle은 같은 청구 방식을 나타내야 합니다.") public boolean isChargeFrequencyConsistent() {
        return rentChargeFrequency == null
                || rentBillingCycle == null
                || rentChargeFrequency == rentBillingCycle.toCanonical();
    }

    /** 누락은 그대로 전달해 기존 초안 상속과 최종 등록의 기본값 적용 순서를 보존한다. */
    public ContractDraftValues toCanonical() {
        if (!isChargeFrequencyConsistent()) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
        ExternalBillingCycle frequency = rentChargeFrequency != null
                ? rentChargeFrequency
                : rentBillingCycle != null ? rentBillingCycle.toCanonical() : null;
        return new ContractDraftValues(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                frequency,
                startDate,
                endDate,
                contractType,
                parkingEnabled,
                vehicleNumber);
    }

    /** 두 HTTP 필드를 하나의 업무 값에서 파생하고 초안의 명시적 null을 보존한다. */
    public static ContractDraftHttpValues from(ContractDraftValues source) {
        if (source == null) {
            return null;
        }
        return new ContractDraftHttpValues(
                source.name(),
                source.roomNumber(),
                source.phone(),
                source.rentPrice(),
                source.maintenanceFee(),
                source.depositAmount(),
                source.paymentDay(),
                source.billingTiming(),
                LegacyRentBillingCycle.from(source.rentBillingCycle()),
                source.rentBillingCycle(),
                source.startDate(),
                source.endDate(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber());
    }

    /** @deprecated rentChargeFrequency를 사용한다. */
    @Deprecated(forRemoval = true)
    public LegacyRentBillingCycle rentBillingCycle() {
        return rentBillingCycle;
    }
}
