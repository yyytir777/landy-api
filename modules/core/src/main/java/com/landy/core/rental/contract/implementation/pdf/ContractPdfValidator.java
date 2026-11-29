package com.landy.core.rental.contract.implementation.pdf;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;

/** 기존 데이터의 표현 범위를 검증한다. 연세를 월세로 잘못 출력하지 않는다. */
@Component
public class ContractPdfValidator {

    /** 입력값을 노출하지 않고 필드명과 검증 사유만 반환한다. */
    public void validate(ContractPdfRequest r) {
        require(r != null, "request");
        require("rental-v2".equals(r.templateVersion()), "templateVersion");
        require(r.tenantName() != null && !r.tenantName().isBlank(), "tenantName");
        require(r.rentBillingCycle() == ExternalBillingCycle.MONTHLY, "rentBillingCycle");
        amount(r.deposit(), "deposit");
        amount(r.rentPrice(), "rentPrice");
        if (r.billingTiming() == null) throw new IllegalArgumentException("billingTiming: required");
        amount(r.managementFee(), "managementFee");
        require(r.paymentDay() != null && r.paymentDay() >= 1 && r.paymentDay() <= 31, "paymentDay");
        require(r.startDate() != null, "startDate");
        date(r.startDate(), "startDate");
        date(r.endDate(), "endDate");
        require(r.endDate() == null || !r.endDate().isBefore(r.startDate()), "period");
        text(r.landlordPhone(), "landlordPhone");
        text(r.tenantName(), "tenantName");
        text(r.tenantPhone(), "tenantPhone");
        text(r.propertyAddress(), "propertyAddress");
        text(r.roomName(), "roomName");
    }
    /** 저장된 금액 0을 허용하되 미입력과 음수는 거절한다. */
    private static void amount(Long value, String field) {
        require(value != null && value >= 0, field);
    }
    /** 선택 종료일은 생략할 수 있으며 년도는 양식 네 자리 범위를 따른다. */
    private static void date(LocalDate value, String field) {
        require(value == null || value.getYear() >= 1 && value.getYear() <= 9999, field);
    }
    /** 단일 줄 입력의 제어 문자와 과도한 길이를 거절한다. */
    private static void text(String value, String field) {
        require(
                value == null || value.length() <= 10000 && value.codePoints().noneMatch(Character::isISOControl),
                field);
    }
    /** 입력 원문 없이 실패한 필드만 알린다. */
    private static void require(boolean valid, String field) {
        if (!valid) throw new IllegalArgumentException(field + ": invalid");
    }
}
