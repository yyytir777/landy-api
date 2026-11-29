package com.landy.core.rental.payment.application.calculation;

public final class PaymentRuleViolationException extends RuntimeException {

    private final PaymentRuleViolation violation;

    public PaymentRuleViolationException(PaymentRuleViolation violation) {
        super(violation.name());
        this.violation = violation;
    }

    public PaymentRuleViolation violation() {
        return violation;
    }
}
