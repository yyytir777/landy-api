package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminSignupResponse;
import com.landy.admin.application.dto.AdminSignupResponse.DailyCount;
import com.landy.admin.application.readmodel.AdminSignupDailyCount;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminSignupQueryRepository;

/** 관리자 홈의 가입 기간을 검증하고 원장 집계를 연속된 서울 날짜 7개로 채워 반환한다. */
@Component
@RequiredArgsConstructor
public class AdminSignupReader {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Pattern DATE_PATTERN = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private final AdminSignupQueryRepository adminSignupQueryRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 두 날짜 생략 시 서울의 최근 7일을 조회하며, 지정 기간은 오늘 이하의 정확한 7일만 허용한다. */
    @Transactional(readOnly = true)
    public AdminSignupResponse read(String startDate, String endDate) {
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        LocalDate start;
        LocalDate end;
        if (startDate == null && endDate == null) {
            start = today.minusDays(6);
            end = today;
        } else {
            start = parseDate(startDate);
            end = parseDate(endDate);
            if (!end.equals(start.plusDays(6)) || end.isAfter(today)) {
                throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
            }
        }

        LocalDateTime startInclusive = start.atStartOfDay();
        LocalDateTime endExclusive = end.plusDays(1).atStartOfDay();
        List<AdminSignupDailyCount> signupRows =
                adminSignupQueryRepository.findDailyCounts(startInclusive, endExclusive);
        Map<LocalDate, Long> countsByDate = signupRows.stream()
                .collect(Collectors.toMap(AdminSignupDailyCount::date, AdminSignupDailyCount::count));
        List<DailyCount> dailyCounts = new ArrayList<>(7);
        long totalCount = 0;
        for (int offset = 0; offset < 7; offset++) {
            LocalDate date = start.plusDays(offset);
            long count = countsByDate.getOrDefault(date, 0L);
            dailyCounts.add(DailyCount.of(date, count));
            totalCount += count;
        }
        OffsetDateTime generatedAt = OffsetDateTime.now(clock.withZone(SEOUL));
        return AdminSignupResponse.of(start, end, SEOUL.getId(), totalCount, dailyCounts, generatedAt);
    }

    /** 생략·빈 값·완화된 날짜 형식을 기본 기간으로 바꾸지 않고 실제 yyyy-MM-dd 날짜만 받아들인다. */
    private LocalDate parseDate(String value) {
        if (value == null || !DATE_PATTERN.matcher(value).matches()) {
            throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() < 1) {
                throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
            }
            return date;
        } catch (DateTimeParseException exception) {
            throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID, exception);
        }
    }
}
