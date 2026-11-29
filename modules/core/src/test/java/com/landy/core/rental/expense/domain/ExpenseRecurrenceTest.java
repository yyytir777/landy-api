package com.landy.core.rental.expense.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.RecurrenceFrequency;
import com.landy.core.rental.expense.domain.vo.ExpenseRecurrence;

class ExpenseRecurrenceTest {

    @Test
    void monthlyClampingReturnsToOriginalDayAndJumpsAcrossYears() {
        ExpenseRecurrence recurrence = new ExpenseRecurrence(RecurrenceFrequency.MONTHLY, 1, date("2025-01-31"));
        assertThat(recurrence.datesBetween(date("2026-01-01"), date("2026-04-30")))
                .containsExactly(date("2026-01-31"), date("2026-02-28"), date("2026-03-31"), date("2026-04-30"));
        assertThat(recurrence.occursOn(date("2026-03-28"))).isFalse();
    }

    @Test
    void leapYearAnchorReturnsToFebruary29() {
        ExpenseRecurrence recurrence = new ExpenseRecurrence(RecurrenceFrequency.YEARLY, 1, date("2024-02-29"));
        assertThat(recurrence.datesBetween(date("2025-01-01"), date("2028-12-31")))
                .containsExactly(date("2025-02-28"), date("2026-02-28"), date("2027-02-28"), date("2028-02-29"));
    }

    @Test
    void arbitraryDayAndWeekIntervalsKeepTheirOriginalPhase() {
        ExpenseRecurrence daily = new ExpenseRecurrence(RecurrenceFrequency.DAILY, 5, date("2025-06-15"));
        assertThat(daily.datesBetween(date("2026-03-01"), date("2026-03-12")))
                .containsExactly(date("2026-03-02"), date("2026-03-07"), date("2026-03-12"));
        ExpenseRecurrence weekly = new ExpenseRecurrence(RecurrenceFrequency.WEEKLY, 1, date("2026-09-01"));
        assertThat(weekly.datesBetween(date("2026-09-08"), date("2026-09-22")))
                .containsExactly(date("2026-09-08"), date("2026-09-15"), date("2026-09-22"));
        assertThat(new ExpenseRecurrence(RecurrenceFrequency.DAILY, 3, date("2026-09-01"))
                        .datesBetween(date("2026-09-02"), date("2026-09-07")))
                .containsExactly(date("2026-09-04"), date("2026-09-07"));
    }

    @Test
    void segmentBoundsAreInclusiveStartAndExclusiveEnd() {
        Expense rule = Expense.builder()
                .recurring(true)
                .amount(10_000L)
                .recurrenceFrequency(RecurrenceFrequency.MONTHLY)
                .recurrenceInterval(1)
                .recurrenceAnchorDate(date("2025-06-15"))
                .recurrenceEffectiveFrom(date("2026-02-15"))
                .recurrenceEffectiveTo(date("2026-04-15"))
                .build();
        assertThat(rule.datesBetween(date("2025-01-01"), date("2026-12-31")))
                .containsExactly(date("2026-02-15"), date("2026-03-15"));
        assertThat(rule.occursOn(date("2026-04-15"))).isFalse();
    }

    @Test
    void veryLargeIntervalsAndEmptyWindowsDoNotOverflowOrScanHistory() {
        ExpenseRecurrence recurrence =
                new ExpenseRecurrence(RecurrenceFrequency.YEARLY, Integer.MAX_VALUE, date("2026-09-15"));
        assertThat(recurrence.datesBetween(date("2026-01-01"), date("2027-01-01")))
                .containsExactly(date("2026-09-15"));
        assertThat(recurrence.datesBetween(date("2027-01-01"), date("2027-02-01")))
                .isEmpty();
        assertThat(recurrence.datesBetween(date("2026-09-15"), date("2026-09-14")))
                .isEmpty();
        assertThat(new ExpenseRecurrence(RecurrenceFrequency.DAILY, 1, date("1900-01-01"))
                        .datesBetween(date("9999-01-01"), date("9999-01-02")))
                .containsExactly(date("9999-01-01"), date("9999-01-02"));
    }

    private LocalDate date(String value) {
        return LocalDate.parse(value);
    }
}
