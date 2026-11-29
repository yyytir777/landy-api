package com.landy.core.rental.expense.application;

import java.time.LocalDate;
import java.time.YearMonth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.expense.implementation.ExpenseManager;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.expense.application.ExpenseUseCase;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

@Service
@RequiredArgsConstructor
public class ExpenseService implements ExpenseUseCase {

    private final ExpenseManager expenseManager;

    @Transactional
    @Override
    public Long create(Long userId, CreateExpenseCommand creation) {
        return expenseManager.create(userId, creation);
    }

    @Transactional
    @Override
    public ExpenseResponse replace(
            Long userId,
            Long expenseId,
            LocalDate scheduledDate,
            ExternalExpenseScope scope,
            SaveExpenseCommand command) {
        return expenseManager.replace(userId, expenseId, scheduledDate, scope, command);
    }

    @Transactional
    @Override
    public void delete(Long userId, Long expenseId, LocalDate scheduledDate, ExternalExpenseScope scope) {
        expenseManager.delete(userId, expenseId, scheduledDate, scope);
    }

    @Override
    public ExpenseResponse getExpense(Long userId, Long expenseId, LocalDate scheduledDate) {
        return expenseManager.getExpense(userId, expenseId, scheduledDate);
    }

    @Override
    public ExpenseListResponse getExpenses(
            Long userId,
            YearMonth month,
            Long propertyId,
            ExternalExpenseCategory category,
            ExternalExpenseType type,
            LocalDate from,
            LocalDate to,
            PageQuery pageQuery) {
        return expenseManager.getExpenses(userId, month, propertyId, category, type, from, to, pageQuery);
    }
}
