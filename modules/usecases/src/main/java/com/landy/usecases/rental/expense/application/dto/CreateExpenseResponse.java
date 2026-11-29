package com.landy.usecases.rental.expense.application.dto;

import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

public record CreateExpenseResponse(ExternalExpenseType type, Long expenseId) {

    public static CreateExpenseResponse from(ExternalExpenseType type, Long expenseId) {
        return new CreateExpenseResponse(type, expenseId);
    }
}
