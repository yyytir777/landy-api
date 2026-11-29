package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

class AdminSearchDatesTest {
    @Test
    void inclusiveDatesUseAnExclusiveNextDayBoundaryAndAllowOpenEndedRanges() {
        LocalDate day = LocalDate.of(2026, 10, 5);
        AdminSearchDates.validate(day, day);
        AdminSearchDates.validate(null, day);
        AdminSearchDates.validate(day, null);
        assertThat(AdminSearchDates.start(day)).isEqualTo(day.atStartOfDay());
        assertThat(AdminSearchDates.endExclusive(day)).isEqualTo(day.plusDays(1).atStartOfDay());
        assertThat(AdminSearchDates.start(null)).isNull();
        assertThat(AdminSearchDates.endExclusive(null)).isNull();
    }

    @Test
    void reversedAndOverflowingRangesAreInvalidInputInsteadOfUnboundedQueries() {
        LocalDate day = LocalDate.of(2026, 10, 5);
        assertThatThrownBy(() -> AdminSearchDates.validate(day.plusDays(1), day))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(AdminErrorCode.INVALID_REQUEST));
        assertThatThrownBy(() -> AdminSearchDates.endExclusive(LocalDate.MAX))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(AdminErrorCode.INVALID_REQUEST));
    }
}
