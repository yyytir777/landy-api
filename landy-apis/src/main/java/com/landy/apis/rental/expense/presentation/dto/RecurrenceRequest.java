package com.landy.apis.rental.expense.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import com.landy.usecases.rental.expense.application.dto.RecurrenceCommand;
import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

public record RecurrenceRequest(
        @NotNull ExternalRecurrenceFrequency frequency,
        @NotNull @Positive Integer interval,
        LocalDate endDate) {

    public RecurrenceCommand toCommand() {
        return new RecurrenceCommand(frequency, interval, endDate);
    }
}
