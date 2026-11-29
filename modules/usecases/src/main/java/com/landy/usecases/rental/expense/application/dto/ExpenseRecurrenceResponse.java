package com.landy.usecases.rental.expense.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

public record ExpenseRecurrenceResponse(
        ExternalRecurrenceFrequency frequency, int interval, LocalDate anchorDate, LocalDate endDate) {
    public static ExpenseRecurrenceResponse of(
            ExternalRecurrenceFrequency frequency, int interval, LocalDate anchorDate, LocalDate endDate) {
        return new ExpenseRecurrenceResponse(frequency, interval, anchorDate, endDate);
    }
}
