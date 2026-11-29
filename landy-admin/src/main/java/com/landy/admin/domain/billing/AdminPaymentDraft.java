package com.landy.admin.domain.billing;

import java.time.LocalDate;
import java.time.YearMonth;

import com.landy.admin.domain.type.AdminPaymentSource;

/** 저장 전의 납부 한 건이다. 귀속월은 저장할 때 월초 날짜로 바꾼다. */
public record AdminPaymentDraft(
        YearMonth billingMonth,
        LocalDate paidAt,
        long amount,
        long rentAmount,
        long maintenanceAmount,
        AdminPaymentSource paymentSource) {}
