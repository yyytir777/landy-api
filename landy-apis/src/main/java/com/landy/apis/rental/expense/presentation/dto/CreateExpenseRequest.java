package com.landy.apis.rental.expense.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.application.dto.RentalInputConstraints;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

public record CreateExpenseRequest(
        @NotNull ExternalExpenseType type,
        @Positive Long propertyId,
        @Positive Long roomId,

        @NotNull @Positive @Max(RentalInputConstraints.MAX_AMOUNT) Long amount,

        @NotNull LocalDate spentAt,
        @NotNull ExternalExpenseCategory category,
        @Size(max = 100) String title,
        @Valid RecurrenceRequest recurrence) {

    public CreateExpenseCommand toCommand() {
        return new CreateExpenseCommand(
                type,
                new SaveExpenseCommand(
                        propertyId,
                        roomId,
                        amount,
                        spentAt,
                        category,
                        title,
                        recurrence == null ? null : recurrence.toCommand()));
    }
}
