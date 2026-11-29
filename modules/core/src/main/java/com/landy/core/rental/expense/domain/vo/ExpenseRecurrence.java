package com.landy.core.rental.expense.domain.vo;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.landy.core.rental.expense.domain.type.RecurrenceFrequency;

/** 원래 기준일에서 회차를 계산한다. 말일 보정 후에도 다음 달에는 원래 일자로 돌아간다. */
public record ExpenseRecurrence(RecurrenceFrequency frequency, int interval, LocalDate anchorDate) {

    public ExpenseRecurrence {
        Objects.requireNonNull(frequency);
        Objects.requireNonNull(anchorDate);
        if (interval <= 0) {
            throw new IllegalArgumentException("반복 간격은 양수여야 합니다.");
        }
    }

    /** 과거 회차를 순회하지 않고 요청 기간의 첫 후보로 이동한다. 양끝 날짜를 포함한다. */
    public List<LocalDate> datesBetween(LocalDate from, LocalDate to) {
        if (from.isAfter(to) || to.isBefore(anchorDate)) {
            return List.of();
        }
        long distance = switch (frequency) {
            case DAILY -> ChronoUnit.DAYS.between(anchorDate, from);
            case WEEKLY -> ChronoUnit.DAYS.between(anchorDate, from) / 7;
            case MONTHLY -> ChronoUnit.MONTHS.between(YearMonth.from(anchorDate), YearMonth.from(from));
            case YEARLY -> (long) from.getYear() - anchorDate.getYear();
        };
        long index = Math.max(0, distance / interval);
        List<LocalDate> dates = new ArrayList<>();
        while (true) {
            LocalDate date = dateAt(index++);
            if (date == null || date.isAfter(to)) {
                break;
            }
            if (!date.isBefore(from)) {
                dates.add(date);
            }
        }
        return List.copyOf(dates);
    }

    public boolean occursOn(LocalDate date) {
        return !datesBetween(date, date).isEmpty();
    }

    private LocalDate dateAt(long index) {
        try {
            long offset = Math.multiplyExact(index, interval);
            return switch (frequency) {
                case DAILY -> anchorDate.plusDays(offset);
                case WEEKLY -> anchorDate.plusWeeks(offset);
                case MONTHLY -> anchorDate.plusMonths(offset);
                case YEARLY -> anchorDate.plusYears(offset);
            };
        } catch (DateTimeException | ArithmeticException exception) {
            // 매우 큰 유효 간격은 조회 가능한 날짜 범위를 넘어설 수 있다. 그 이후에는 회차가 없다.
            return null;
        }
    }
}
