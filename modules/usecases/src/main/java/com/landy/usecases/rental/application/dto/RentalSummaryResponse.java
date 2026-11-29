package com.landy.usecases.rental.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;

public record RentalSummaryResponse(
        YearMonth month,
        Long propertyId,
        LocalDateTime calculatedAt,
        PeriodSummary current,
        Comparison comparison,
        List<TrendPoint> trend) {

    public record IncomeSummary(
            long amount,
            long paidCount,
            long unpaidCount,
            long scheduledAmount,
            long unpaidAmount,
            long overdueAmount) {}

    public record PeriodSummary(
            YearMonth month,
            LocalDate from,
            LocalDate to,
            LocalDate paymentAsOfDate,
            IncomeSummary income,
            ExpenseSummary expense,
            long netAmount) {}

    public record Comparison(
            ComparisonType type,
            PeriodSummary previous,
            long incomeImpactAmount,
            long expenseImpactAmount,
            long netChangeAmount,
            List<Change> changes) {}

    public record Change(
            ChangeType type,
            ExternalExpenseCategory category,
            long previousAmount,
            long currentAmount,
            long impactAmount) {}

    public record TrendPoint(YearMonth month, long incomeAmount, long expenseAmount, long netAmount) {}

    public enum ComparisonType {
        SAME_PERIOD,
        PREVIOUS_MONTH
    }

    public enum ChangeType {
        INCOME,
        EXPENSE
    }
}
