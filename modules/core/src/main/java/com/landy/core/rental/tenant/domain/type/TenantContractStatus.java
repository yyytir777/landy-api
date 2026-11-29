package com.landy.core.rental.tenant.domain.type;

import java.time.LocalDate;

public enum TenantContractStatus {
    PAST,
    CURRENT,
    FUTURE;

    public static TenantContractStatus from(LocalDate startDate, LocalDate endDate, LocalDate asOfDate) {
        if (asOfDate.isBefore(startDate)) {
            return FUTURE;
        }
        if (endDate != null && asOfDate.isAfter(endDate)) {
            return PAST;
        }
        return CURRENT;
    }
}
