package com.landy.usecases.rental.payment.application.dto;

import java.time.LocalDate;
import java.time.YearMonth;

import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

/** 납부 등록에 필요한 공용 입력이다. HTTP 검증과 무관하게 명시 배분의 생략 여부를 보존한다. */
public record CreatePaymentCommand(
        Long tenantId,
        YearMonth billingMonth,
        LocalDate paidAt,
        Long amount,
        Long rentAmount,
        Long maintenanceAmount,
        ExternalPaymentSource paymentSource) {}
