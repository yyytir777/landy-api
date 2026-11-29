package com.landy.admin.implementation;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 시각 컬럼의 날짜 검색은 시작일 00:00 이상, 종료일 다음날 00:00 미만으로 양끝 날짜를 포함한다. */
public final class AdminSearchDates {
    private AdminSearchDates() {}

    public static void validate(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
    }

    public static LocalDateTime start(LocalDate date) {
        return date == null ? null : date.atStartOfDay();
    }

    public static LocalDateTime endExclusive(LocalDate date) {
        if (date == null) return null;
        try {
            return date.plusDays(1).atStartOfDay();
        } catch (DateTimeException exception) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
    }
}
