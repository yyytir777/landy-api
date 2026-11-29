package com.landy.core.rental.payment.implementation;

import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

public final class PaymentContractMapper {

    private PaymentContractMapper() {}

    public static PaymentSource toDomain(ExternalPaymentSource value) {
        if (value == null) return null;
        return switch (value) {
            case MANUAL -> PaymentSource.MANUAL;
            case BANK_AUTO -> PaymentSource.BANK_AUTO;
            case INITIALIZED -> PaymentSource.INITIALIZED;
        };
    }

    public static ExternalPaymentSource toContract(PaymentSource value) {
        if (value == null) return null;
        return switch (value) {
            case MANUAL -> ExternalPaymentSource.MANUAL;
            case BANK_AUTO -> ExternalPaymentSource.BANK_AUTO;
            case INITIALIZED -> ExternalPaymentSource.INITIALIZED;
        };
    }
}
