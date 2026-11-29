package com.landy.core.rental.contract.implementation.pdf;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

class ContractPdfValidatorTest {
    @Test
    void allowsMissingAddressAndEndDateWithoutLandlordName() {
        new ContractPdfValidator().validate(request(0L, 0L, 0L, 31, ExternalBillingCycle.MONTHLY, null));
    }

    @Test
    void rejectsInvalidAmountsDayPeriodAndYearlyRent() {
        for (ContractPdfRequest r : new ContractPdfRequest[] {
            request(-1L, 0L, 0L, 25, ExternalBillingCycle.MONTHLY, null),
            request(0L, -1L, 0L, 25, ExternalBillingCycle.MONTHLY, null),
            request(0L, 0L, -1L, 25, ExternalBillingCycle.MONTHLY, null),
            request(0L, 0L, 0L, 32, ExternalBillingCycle.MONTHLY, null),
            request(0L, 0L, 0L, 0, ExternalBillingCycle.MONTHLY, null),
            request(0L, 1000000L, 0L, 25, ExternalBillingCycle.ONE_TIME, null),
            request(0L, 0L, 0L, 25, ExternalBillingCycle.MONTHLY, LocalDate.of(2025, 1, 1))
        }) {
            assertThatThrownBy(() -> new ContractPdfValidator().validate(r))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static ContractPdfRequest request(
            Long deposit, Long rent, Long fee, Integer day, ExternalBillingCycle cycle, LocalDate end) {
        return new ContractPdfRequest(
                "rental-v2",
                null,
                "김임차",
                null,
                null,
                null,
                deposit,
                rent,
                fee,
                day,
                cycle,
                ExternalBillingTiming.PREPAID,
                LocalDate.of(2026, 1, 1),
                end);
    }
}
