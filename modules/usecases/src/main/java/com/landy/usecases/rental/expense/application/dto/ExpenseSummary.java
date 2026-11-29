package com.landy.usecases.rental.expense.application.dto;

import java.util.List;

import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;

/** 같은 조회 조건의 전체 지출을 합산하며, 거래가 없는 카테고리도 0으로 반환한다. */
public record ExpenseSummary(long amount, long count, List<CategoryTotal> categories) {

    /**
     * 내역이 없는 카테고리도 0으로 싣는 것이 응답 계약이다. 이 불변식이 깨지면 카테고리를 꺼내 쓰는 쪽이
     * 값 없음을 뒤늦게 NPE로 만나므로, 조립 시점에 막고 {@link #amountOf}가 항상 값을 돌려주게 한다.
     */
    public ExpenseSummary {
        if (categories.stream().map(CategoryTotal::category).distinct().count()
                != ExternalExpenseCategory.values().length) {
            throw new IllegalArgumentException("지출 합계는 모든 카테고리를 포함해야 합니다: " + categories);
        }
        categories = List.copyOf(categories);
    }

    /** 거래가 없는 카테고리도 0으로 보장하므로 어떤 카테고리로 물어도 값이 나온다. */
    public long amountOf(ExternalExpenseCategory category) {
        return categories.stream()
                .filter(total -> total.category() == category)
                .mapToLong(CategoryTotal::amount)
                .findFirst()
                .orElseThrow();
    }

    public record CategoryTotal(ExternalExpenseCategory category, long amount, long count) {

        public static CategoryTotal of(ExternalExpenseCategory category, long amount, long count) {
            return new CategoryTotal(category, amount, count);
        }
    }

    public static ExpenseSummary of(long amount, long count, List<CategoryTotal> categories) {
        return new ExpenseSummary(amount, count, categories);
    }
}
