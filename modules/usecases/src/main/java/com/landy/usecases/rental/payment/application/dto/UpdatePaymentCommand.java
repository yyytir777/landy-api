package com.landy.usecases.rental.payment.application.dto;

import java.time.LocalDate;
import java.time.YearMonth;

import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

/** 납부 수정의 공용 입력이다. null은 기존 값을 유지하거나 기존 배분 정책을 따르는 의미를 보존한다. */
public record UpdatePaymentCommand(
        YearMonth billingMonth,
        LocalDate paidAt,
        Long amount,
        Long rentAmount,
        Long maintenanceAmount,
        ExternalPaymentSource paymentSource) {}
