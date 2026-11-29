package com.landy.core.rental.expense.implementation;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.landy.core.rental.expense.application.readmodel.DailyExpenseTotal;
import com.landy.core.rental.expense.application.readmodel.ExpenseEntry;
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.ExpenseType;
import com.landy.usecases.rental.expense.application.dto.ExpenseRecurrenceResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary.CategoryTotal;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

public final class ExpenseResponseMapper {

    private ExpenseResponseMapper() {}

    public static ExpenseSummary toExpenseSummary(List<DailyExpenseTotal> totals, LocalDate from, LocalDate to) {
        Map<ExpenseCategory, Long> amounts = new EnumMap<>(ExpenseCategory.class);
        Map<ExpenseCategory, Long> counts = new EnumMap<>(ExpenseCategory.class);
        for (DailyExpenseTotal total : totals) {
            if (!total.getSpentAt().isBefore(from) && !total.getSpentAt().isAfter(to)) {
                amounts.merge(total.getCategory(), total.getAmount(), Math::addExact);
                counts.merge(total.getCategory(), total.getCount(), Math::addExact);
            }
        }
        List<CategoryTotal> categories = Arrays.stream(ExpenseCategory.values())
                .map(category -> {
                    ExternalExpenseCategory responseCategory = ExpenseContractMapper.toContract(category);
                    return CategoryTotal.of(
                            responseCategory, amounts.getOrDefault(category, 0L), counts.getOrDefault(category, 0L));
                })
                .toList();
        long totalAmount = categories.stream().mapToLong(CategoryTotal::amount).reduce(0L, Math::addExact);
        long totalCount = categories.stream().mapToLong(CategoryTotal::count).sum();
        return ExpenseSummary.of(totalAmount, totalCount, categories);
    }

    public static ExpenseResponse toExpenseResponse(Expense expense, String propertyName, String roomName) {
        ExpenseEntry entry = ExpenseEntry.once(expense);
        return toExpenseResponse(entry, propertyName, roomName, null);
    }

    public static ExpenseResponse toExpenseResponse(
            ExpenseEntry entry, String propertyName, String roomName, LocalDate endDate) {
        ExternalExpenseType responseType = ExpenseContractMapper.toContract(entry.type());
        ExternalExpenseCategory responseCategory = ExpenseContractMapper.toContract(entry.category());
        LocalDate scheduledDate = entry.type() == ExpenseType.RECURRING ? entry.spentAt() : null;
        ExpenseRecurrenceResponse recurrence = null;
        if (entry.recurrence() != null) {
            ExternalRecurrenceFrequency frequency =
                    ExpenseContractMapper.toContract(entry.recurrence().frequency());
            recurrence = ExpenseRecurrenceResponse.of(
                    frequency, entry.recurrence().interval(), entry.recurrence().anchorDate(), endDate);
        }
        return ExpenseResponse.of(
                responseType,
                entry.expenseId(),
                entry.propertyId(),
                propertyName,
                entry.roomId(),
                roomName,
                entry.amount(),
                entry.spentAt(),
                responseCategory,
                entry.title(),
                scheduledDate,
                recurrence);
    }
}
