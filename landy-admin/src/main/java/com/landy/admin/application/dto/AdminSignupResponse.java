package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 관리자 홈에서 조회한 서울 기준 7일의 계정 최초 생성 건수다. */
public record AdminSignupResponse(
        LocalDate startDate,
        LocalDate endDate,
        String timezone,
        long totalCount,
        List<DailyCount> dailyCounts,
        OffsetDateTime generatedAt) {

    public static AdminSignupResponse of(
            LocalDate startDate,
            LocalDate endDate,
            String timezone,
            long totalCount,
            List<DailyCount> dailyCounts,
            OffsetDateTime generatedAt) {
        return new AdminSignupResponse(startDate, endDate, timezone, totalCount, List.copyOf(dailyCounts), generatedAt);
    }

    public record DailyCount(LocalDate date, long count) {

        public static DailyCount of(LocalDate date, long count) {
            return new DailyCount(date, count);
        }
    }
}
