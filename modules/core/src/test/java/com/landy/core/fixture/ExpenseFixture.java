package com.landy.core.fixture;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;

public final class ExpenseFixture {

    private ExpenseFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long expenseId;
        private Long userId = 1L;
        private Long propertyId = 1L;
        private Long roomId;
        private Long amount = 100_000L;
        private LocalDate spentAt = LocalDate.of(2026, 9, 10);
        private ExpenseCategory category = ExpenseCategory.OTHER;
        private String title;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder expenseId(Long expenseId) {
            this.expenseId = expenseId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder propertyId(Long propertyId) {
            this.propertyId = propertyId;
            return this;
        }

        public Builder roomId(Long roomId) {
            this.roomId = roomId;
            return this;
        }

        public Builder amount(Long amount) {
            this.amount = amount;
            return this;
        }

        public Builder spentAt(LocalDate spentAt) {
            this.spentAt = spentAt;
            return this;
        }

        public Builder category(ExpenseCategory category) {
            this.category = category;
            return this;
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }

        public Expense build() {
            Expense expense = Expense.builder()
                    .userId(userId)
                    .propertyId(propertyId)
                    .roomId(roomId)
                    .amount(amount)
                    .spentAt(spentAt)
                    .category(category)
                    .title(title)
                    .build();
            FixtureReflectionSupport.setField(expense, "expenseId", expenseId);
            FixtureReflectionSupport.setBaseFields(expense, null, null, deletedAt);
            return expense;
        }
    }
}
