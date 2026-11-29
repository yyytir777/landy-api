package com.landy.core.rental.payment.application.calculation;

import java.time.YearMonth;

public record RecordedPaymentSnapshot(
        Long storedPaymentId, YearMonth billingMonth, long amount, long rentAmount, long maintenanceAmount) {}
