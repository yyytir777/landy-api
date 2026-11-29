package com.landy.usecases.rental.expense.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

/** 정기 지출의 반복 주기와 종료일 입력이다. 종료일 생략은 무기한을 뜻한다. */
public record RecurrenceCommand(ExternalRecurrenceFrequency frequency, Integer interval, LocalDate endDate) {}
