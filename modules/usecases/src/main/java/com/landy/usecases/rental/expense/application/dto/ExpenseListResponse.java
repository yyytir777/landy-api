package com.landy.usecases.rental.expense.application.dto;

import java.time.LocalDate;
import java.util.List;

public record ExpenseListResponse(
        LocalDate from,
        LocalDate to,
        LocalDate calculatedDate,
        ExpenseSummary summary,
        ExpenseSummary scheduledSummary,
        List<ExpenseResponse> items,
        int page,
        int size,
        boolean hasNext) {}
