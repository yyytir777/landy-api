package com.landy.core.rental.expense.application.readmodel;

import java.time.LocalDate;

import com.landy.core.rental.expense.domain.type.ExpenseCategory;

/** 저장 방식과 무관하게 수익 요약과 지출 조회가 공유하는 일별·항목별 합계다. */
public interface DailyExpenseTotal {

    LocalDate getSpentAt();

    ExpenseCategory getCategory();

    long getAmount();

    long getCount();
}
