package com.landy.usecases.rental.application;

import java.time.YearMonth;

import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;

/** 선택 월과 건물 범위의 임대 운영 현황을 조회하는 공개 계약이다. */
public interface RentalQueryUseCase {

    /** 선택 월과 건물 범위의 임대 수익을 읽기 전용 트랜잭션에서 집계한다. 현재 월과 과거 월의 비교 기준은 공용 집계 작업에 맡긴다. */
    RentalSummaryResponse getSummary(Long userId, YearMonth month, Long propertyId, int trendMonths);
    /** 실제 일정월의 납부 예정일과 계약 만기를 현재 원장 상태로 조회한다. */
    RentalCalendarResponse getCalendar(Long userId, YearMonth month, Long propertyId);
}
