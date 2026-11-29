package com.landy.core.rental.expense.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.rental.expense.application.readmodel.DailyExpenseTotal;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.implementation.ExpenseResponseMapper;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary.CategoryTotal;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;

class ExpenseSummaryTest {

    private static final LocalDate DAY = LocalDate.of(2026, 9, 12);

    @Test
    @DisplayName("내역이 없는 카테고리도 0으로 싣는다")
    void includesEveryCategoryEvenWithoutEntries() {
        ExpenseSummary summary =
                ExpenseResponseMapper.toExpenseSummary(List.of(total(ExpenseCategory.CLEANING, 3_000L)), DAY, DAY);

        assertThat(summary.categories())
                .extracting(CategoryTotal::category)
                .containsExactly(ExternalExpenseCategory.values());
        assertThat(summary.amountOf(ExternalExpenseCategory.CLEANING)).isEqualTo(3_000L);
        assertThat(summary.amountOf(ExternalExpenseCategory.INSURANCE)).isZero();
    }

    @Test
    @DisplayName("카테고리가 빠진 합계는 만들 수 없다")
    void rejectsSummaryMissingAnyCategory() {
        List<CategoryTotal> partial = List.of(new CategoryTotal(ExternalExpenseCategory.OTHER, 1_000L, 1L));

        assertThatThrownBy(() -> new ExpenseSummary(1_000L, 1L, partial)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("조회 기간 밖의 집계는 합산하지 않는다")
    void excludesTotalsOutsideTheRange() {
        ExpenseSummary summary = ExpenseResponseMapper.toExpenseSummary(
                List.of(total(ExpenseCategory.OTHER, 5_000L)), DAY.plusDays(1), DAY.plusDays(2));

        assertThat(summary.amount()).isZero();
        assertThat(summary.amountOf(ExternalExpenseCategory.OTHER)).isZero();
    }

    private DailyExpenseTotal total(ExpenseCategory category, long amount) {
        return new DailyExpenseTotal() {
            public LocalDate getSpentAt() {
                return DAY;
            }

            public ExpenseCategory getCategory() {
                return category;
            }

            public long getAmount() {
                return amount;
            }

            public long getCount() {
                return 1L;
            }
        };
    }
}
