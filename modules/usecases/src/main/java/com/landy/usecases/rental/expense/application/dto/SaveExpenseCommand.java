package com.landy.usecases.rental.expense.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;

/** 일회성·정기 지출 생성·교체의 공용 입력이다. 연결과 반복 조건의 null을 호출 시점 그대로 전달한다. */
public record SaveExpenseCommand(
        Long propertyId,
        Long roomId,
        Long amount,
        LocalDate spentAt,
        ExternalExpenseCategory category,
        String title,
        RecurrenceCommand recurrence) {}
