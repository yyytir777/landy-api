package com.landy.core.rental.payment.implementation;

import java.time.YearMonth;
import java.util.List;

import org.springframework.data.domain.Slice;

import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

public final class PaymentResponseMapper {

    private PaymentResponseMapper() {}

    public static PaymentListResponse toPaymentListResponse(Slice<Payment> payments) {
        List<PaymentResponse> paymentResponses =
                payments.stream().map(PaymentResponseMapper::toPaymentResponse).toList();
        return PaymentListResponse.of(
                paymentResponses, payments.getNumber() + 1, payments.getSize(), payments.hasNext());
    }

    public static PaymentResponse toPaymentResponse(Payment payment) {
        YearMonth billingMonth = YearMonth.from(payment.getBillingMonth());
        ExternalPaymentSource paymentSource = PaymentContractMapper.toContract(payment.getPaymentSource());
        return PaymentResponse.of(
                payment.getPaymentId(),
                payment.getTenantId(),
                billingMonth,
                payment.getPaidAt(),
                payment.getAmount(),
                payment.getRentAmount(),
                payment.getMaintenanceAmount(),
                paymentSource,
                payment.getUpdatedAt());
    }
}
