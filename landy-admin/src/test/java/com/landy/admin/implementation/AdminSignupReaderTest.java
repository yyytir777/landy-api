package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.admin.application.dto.AdminSignupResponse;
import com.landy.admin.application.dto.AdminSignupResponse.DailyCount;
import com.landy.admin.application.readmodel.AdminSignupDailyCount;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminSignupQueryRepository;

/** 날짜 입력 정책과 서울 날짜의 7일 응답 조립은 DB 준비 없이 검증한다. 실제 SQL 경계는 Postgres 테스트가 맡는다. */
class AdminSignupReaderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-24T15:30:00Z"), ZoneOffset.UTC);

    private final AdminSignupQueryRepository adminSignupQueryRepository = mock(AdminSignupQueryRepository.class);
    private final AdminSignupReader adminSignupReader = new AdminSignupReader(adminSignupQueryRepository, CLOCK);

    @Test
    void omittedDatesUseSevenSeoulDaysAndFillMissingDatesFromOneRangeQuery() {
        LocalDateTime start = LocalDateTime.of(2026, 10, 19, 0, 0);
        LocalDateTime endExclusive = LocalDateTime.of(2026, 10, 26, 0, 0);
        when(adminSignupQueryRepository.findDailyCounts(start, endExclusive))
                .thenReturn(List.of(
                        new AdminSignupDailyCount(LocalDate.of(2026, 10, 19), 3_000_000_000L),
                        new AdminSignupDailyCount(LocalDate.of(2026, 10, 23), 2),
                        new AdminSignupDailyCount(LocalDate.of(2026, 10, 25), 1)));

        AdminSignupResponse response = adminSignupReader.read(null, null);

        assertThat(response.startDate()).isEqualTo(LocalDate.of(2026, 10, 19));
        assertThat(response.endDate()).isEqualTo(LocalDate.of(2026, 10, 25));
        assertThat(response.timezone()).isEqualTo("Asia/Seoul");
        assertThat(response.generatedAt()).isEqualTo(OffsetDateTime.parse("2026-10-25T00:30:00+09:00"));
        assertThat(response.generatedAt().getOffset()).isEqualTo(ZoneOffset.ofHours(9));
        assertThat(response.totalCount()).isEqualTo(3_000_000_003L);
        assertThat(response.dailyCounts())
                .containsExactly(
                        new DailyCount(LocalDate.of(2026, 10, 19), 3_000_000_000L),
                        new DailyCount(LocalDate.of(2026, 10, 20), 0),
                        new DailyCount(LocalDate.of(2026, 10, 21), 0),
                        new DailyCount(LocalDate.of(2026, 10, 22), 0),
                        new DailyCount(LocalDate.of(2026, 10, 23), 2),
                        new DailyCount(LocalDate.of(2026, 10, 24), 0),
                        new DailyCount(LocalDate.of(2026, 10, 25), 1));
        verify(adminSignupQueryRepository).findDailyCounts(start, endExclusive);
        verifyNoMoreInteractions(adminSignupQueryRepository);
    }

    @ParameterizedTest
    @CsvSource({"2025-12-29, 2026-01-04, 2026-01-05", "2024-02-26, 2024-03-03, 2024-03-04"})
    void emptyPastPeriodsKeepAllSevenDatesAcrossYearAndLeapDayBoundaries(
            String startValue, String endValue, String exclusiveValue) {
        LocalDate start = LocalDate.parse(startValue);
        LocalDate end = LocalDate.parse(endValue);
        LocalDateTime endExclusive = LocalDate.parse(exclusiveValue).atStartOfDay();
        when(adminSignupQueryRepository.findDailyCounts(start.atStartOfDay(), endExclusive))
                .thenReturn(List.of());

        AdminSignupResponse response = adminSignupReader.read(startValue, endValue);

        assertThat(response.startDate()).isEqualTo(start);
        assertThat(response.endDate()).isEqualTo(end);
        assertThat(response.totalCount()).isZero();
        assertThat(response.dailyCounts()).hasSize(7);
        assertThat(response.dailyCounts().getFirst().date()).isEqualTo(start);
        assertThat(response.dailyCounts().getLast().date()).isEqualTo(end);
        assertThat(response.dailyCounts())
                .allSatisfy(day -> assertThat(day.count()).isZero());
        assertThat(response.dailyCounts())
                .extracting(DailyCount::date)
                .doesNotHaveDuplicates()
                .isSorted();
        verify(adminSignupQueryRepository).findDailyCounts(start.atStartOfDay(), endExclusive);
        verifyNoMoreInteractions(adminSignupQueryRepository);
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "NULL",
            ignoreLeadingAndTrailingWhitespace = false,
            value = {
                "NULL,2026-10-25",
                "2026-10-19,NULL",
                "'',2026-10-25",
                "2026-10-19,''",
                "'',''",
                "' ',2026-10-25",
                "' 2026-10-19',2026-10-25",
                "2026-10-19,'2026-10-25 '",
                "2026-10-1,2026-10-07",
                "2026-1-01,2026-01-07",
                "+2026-10-19,2026-10-25",
                "2026-10-19T00:00:00,2026-10-25",
                "2026-02-29,2026-03-07",
                "2026-04-31,2026-05-07",
                "0000-01-01,0000-01-07",
                "2026-10-25,2026-10-19",
                "2026-10-19,2026-10-24",
                "2026-10-18,2026-10-25",
                "2026-10-20,2026-10-26"
            })
    void invalidOrFuturePeriodsAreQueryErrorsBeforeReadingTheDatabase(String startDate, String endDate) {
        assertThatThrownBy(() -> adminSignupReader.read(startDate, endDate))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        exception ->
                                assertThat(exception.getErrorCode()).isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID));
        verifyNoInteractions(adminSignupQueryRepository);
    }
}
