package com.landy.usecases.rental.expense.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

public record ExpenseResponse(
        ExternalExpenseType type,
        Long expenseId,
        Long propertyId,
        String propertyName,
        Long roomId,
        String roomName,
        long amount,
        LocalDate spentAt,
        ExternalExpenseCategory category,
        String title,
        LocalDate scheduledDate,
        ExpenseRecurrenceResponse recurrence) {

    public static ExpenseResponse of(
            ExternalExpenseType type,
            Long expenseId,
            Long propertyId,
            String propertyName,
            Long roomId,
            String roomName,
            long amount,
            LocalDate spentAt,
            ExternalExpenseCategory category,
            String title,
            LocalDate scheduledDate,
            ExpenseRecurrenceResponse recurrence) {
        return new ExpenseResponse(
                type,
                expenseId,
                propertyId,
                propertyName,
                roomId,
                roomName,
                amount,
                spentAt,
                category,
                title,
                scheduledDate,
                recurrence);
    }
}
