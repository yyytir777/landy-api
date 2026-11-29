package com.landy.core.rental.expense.domain.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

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
import com.landy.core.rental.expense.domain.type.RecurrenceFrequency;
import com.landy.core.rental.expense.domain.vo.ExpenseRecurrence;

/** 일회성 지출 또는 적용 기간별 정기 규칙. 분할된 규칙은 최초 지출 ID로 같은 묶음을 유지한다. */
@Entity
@Table(name = "expenses")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Expense extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "expense_id")
    private Long expenseId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id")
    private Long propertyId;

    @Column(name = "room_id")
    private Long roomId;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "spent_at")
    private LocalDate spentAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 40)
    private ExpenseCategory category;

    @Column(name = "title", length = 100)
    private String title;

    @Column(name = "is_recurring", nullable = false)
    private boolean recurring;

    @Column(name = "recurrence_root_id")
    private Long recurrenceRootId;

    @Enumerated(EnumType.STRING)
    @Column(name = "recurrence_frequency", length = 10)
    private RecurrenceFrequency recurrenceFrequency;

    @Column(name = "recurrence_interval")
    private Integer recurrenceInterval;

    @Column(name = "recurrence_anchor_date")
    private LocalDate recurrenceAnchorDate;

    @Column(name = "recurrence_effective_from")
    private LocalDate recurrenceEffectiveFrom;

    @Column(name = "recurrence_effective_to")
    private LocalDate recurrenceEffectiveTo;

    @Column(name = "recurrence_terminated_on")
    private LocalDate recurrenceTerminatedOn;

    @Builder
    private Expense(
            final Long userId,
            final Long propertyId,
            final Long roomId,
            final Long amount,
            final LocalDate spentAt,
            final ExpenseCategory category,
            final String title,
            final boolean recurring,
            final Long recurrenceRootId,
            final RecurrenceFrequency recurrenceFrequency,
            final Integer recurrenceInterval,
            final LocalDate recurrenceAnchorDate,
            final LocalDate recurrenceEffectiveFrom,
            final LocalDate recurrenceEffectiveTo) {
        this.userId = userId;
        replace(propertyId, roomId, amount, spentAt, category, title);
        this.recurring = recurring;
        this.recurrenceRootId = recurrenceRootId;
        this.recurrenceFrequency = recurrenceFrequency;
        this.recurrenceInterval = recurrenceInterval;
        this.recurrenceAnchorDate = recurrenceAnchorDate;
        this.recurrenceEffectiveFrom = recurrenceEffectiveFrom;
        this.recurrenceEffectiveTo = recurrenceEffectiveTo;
    }

    /** PUT의 전체 폼을 반영한다. 선택값의 null은 기존 값 제거를 뜻한다. 빌더도 이 경로로 금액을 검증한다. */
    public void replace(
            Long propertyId, Long roomId, Long amount, LocalDate spentAt, ExpenseCategory category, String title) {
        this.propertyId = propertyId;
        this.roomId = roomId;
        this.amount = new Money(amount).won();
        this.spentAt = spentAt;
        this.category = category;
        this.title = title == null || title.isBlank() ? null : title.strip();
    }

    public Long seriesId() {
        return recurrenceRootId == null ? expenseId : recurrenceRootId;
    }

    public ExpenseRecurrence recurrence() {
        return new ExpenseRecurrence(recurrenceFrequency, recurrenceInterval, recurrenceAnchorDate);
    }

    public boolean occursOn(LocalDate date) {
        return recurring
                && !isDeleted()
                && !date.isBefore(recurrenceEffectiveFrom)
                && (recurrenceEffectiveTo == null || date.isBefore(recurrenceEffectiveTo))
                && recurrence().occursOn(date);
    }

    public List<LocalDate> datesBetween(LocalDate from, LocalDate to) {
        if (!recurring || isDeleted()) {
            return List.of();
        }
        LocalDate lower = from.isAfter(recurrenceEffectiveFrom) ? from : recurrenceEffectiveFrom;
        LocalDate upper = recurrenceEffectiveTo != null && !to.isBefore(recurrenceEffectiveTo)
                ? recurrenceEffectiveTo.minusDays(1)
                : to;
        ExpenseRecurrence recurrence = recurrence();
        return recurrence.datesBetween(lower, upper);
    }

    /** 최초 회차부터 수정해도 외부 묶음 ID를 유지한다. 금액·카테고리·제목은 전체 값이다. */
    public void replaceRule(
            Long amount,
            ExpenseCategory category,
            String title,
            RecurrenceFrequency frequency,
            Integer interval,
            LocalDate anchorDate,
            LocalDate effectiveFrom,
            LocalDate effectiveTo) {
        this.amount = new Money(amount).won();
        this.category = category;
        this.title = title == null || title.isBlank() ? null : title.strip();
        this.recurrenceFrequency = frequency;
        this.recurrenceInterval = interval;
        this.recurrenceAnchorDate = anchorDate;
        this.recurrenceEffectiveFrom = effectiveFrom;
        this.recurrenceEffectiveTo = effectiveTo;
    }

    /** 제외 종료일 이전 회차를 보존한다. 적용 시작 전 종료되는 규칙은 soft delete한다. */
    public void endAt(LocalDate endExclusive, LocalDateTime now) {
        if (!recurrenceEffectiveFrom.isBefore(endExclusive)) {
            markDeleted(now);
        } else if (recurrenceEffectiveTo == null || recurrenceEffectiveTo.isAfter(endExclusive)) {
            recurrenceEffectiveTo = endExclusive;
        }
    }

    /** 부모 삭제·이동으로 확정한 마지막 허용일은 최초 규칙에 보존하며 이후 이동으로 늘리지 않는다. */
    public void terminateRecurrence(LocalDate lastAllowedDate) {
        if (!recurring || recurrenceRootId != null) {
            throw new IllegalStateException("정기 지출 종료 상한은 최초 규칙에만 기록할 수 있습니다.");
        }
        if (recurrenceTerminatedOn == null || lastAllowedDate.isBefore(recurrenceTerminatedOn)) {
            recurrenceTerminatedOn = lastAllowedDate;
        }
    }
}
