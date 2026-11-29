package com.landy.usecases.rental.tenant.application.dto;

import java.time.YearMonth;

import com.landy.usecases.rental.payment.application.dto.PaymentResponse;

/** 청구와 실제 납부를 귀속월로 결합한다. 청구 또는 납부가 없으면 해당 필드는 생략한다. */
public record TenantBillingRow(YearMonth billingMonth, TenantBillingSummary billing, PaymentResponse payment) {

    public static TenantBillingRow of(YearMonth billingMonth, TenantBillingSummary billing, PaymentResponse payment) {
        return new TenantBillingRow(billingMonth, billing, payment);
    }
}
