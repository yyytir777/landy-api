package com.landy.core.rental.expense.domain.entity;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.ExpenseExceptionType;

/** 최초 규칙 ID와 원래 회차 날짜로 식별하는 개별 수정·삭제. 일회성 지출로 변환하지 않는다. */
@Entity
@Table(name = "expense_exceptions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExpenseException extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "expense_exception_id")
    private Long expenseExceptionId;

    @Column(name = "recurrence_root_id", nullable = false)
    private Long recurrenceRootId;

    @Column(name = "scheduled_date", nullable = false)
    private LocalDate scheduledDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "exception_type", nullable = false, length = 10)
    private ExpenseExceptionType exceptionType;

    @Column(name = "override_amount")
    private Long overrideAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "override_category", length = 40)
    private ExpenseCategory overrideCategory;

    @Column(name = "override_title", length = 100)
    private String overrideTitle;

    @Builder
    private ExpenseException(final Long recurrenceRootId, final LocalDate scheduledDate) {
        this.recurrenceRootId = recurrenceRootId;
        this.scheduledDate = scheduledDate;
    }

    public void override(Long overrideAmount, ExpenseCategory overrideCategory, String overrideTitle) {
        restore();
        this.exceptionType = ExpenseExceptionType.OVERRIDE;
        this.overrideAmount = new Money(overrideAmount).won();
        this.overrideCategory = overrideCategory;
        this.overrideTitle = overrideTitle == null || overrideTitle.isBlank() ? null : overrideTitle.strip();
    }

    public void skip() {
        restore();
        this.exceptionType = ExpenseExceptionType.SKIP;
        this.overrideAmount = null;
        this.overrideCategory = null;
        this.overrideTitle = null;
    }
}
