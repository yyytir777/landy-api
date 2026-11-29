package com.landy.core.rental.billing.domain;

import java.time.LocalDate;
import java.time.YearMonth;

public record BillingContractPeriod(LocalDate startDate, LocalDate endDate) {

    public YearMonth anchorMonth() {
        return YearMonth.from(startDate);
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(startDate) && (endDate == null || !date.isAfter(endDate));
    }
}
