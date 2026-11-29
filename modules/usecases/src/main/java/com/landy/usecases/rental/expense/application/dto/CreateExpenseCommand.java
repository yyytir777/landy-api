package com.landy.usecases.rental.expense.application.dto;

import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

/** 일회성 또는 정기 지출을 만드는 입력이다. 반복 조건의 미입력 의미를 유지한다. */
public record CreateExpenseCommand(ExternalExpenseType type, SaveExpenseCommand expense) {}
