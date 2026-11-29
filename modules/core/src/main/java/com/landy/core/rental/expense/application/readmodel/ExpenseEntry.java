package com.landy.core.rental.expense.application.readmodel;

import java.time.LocalDate;

import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.ExpenseType;
import com.landy.core.rental.expense.domain.vo.ExpenseRecurrence;

/** 조회에서만 존재하는 지출 한 회차. expenseId는 일회성 행 또는 정기 묶음의 최초 규칙 ID다. */
public record ExpenseEntry(
        ExpenseType type,
        Long expenseId,
        Long propertyId,
        Long roomId,
        long amount,
        LocalDate spentAt,
        ExpenseCategory category,
        String title,
        ExpenseRecurrence recurrence) {

    public static ExpenseEntry once(Expense expense) {
        return new ExpenseEntry(
                ExpenseType.ONCE,
                expense.getExpenseId(),
                expense.getPropertyId(),
                expense.getRoomId(),
                expense.getAmount(),
                expense.getSpentAt(),
                expense.getCategory(),
                expense.getTitle(),
                null);
    }
}
