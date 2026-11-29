package com.landy.core.rental.application;

import java.time.YearMonth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.implementation.RentalCalendarReader;
import com.landy.core.rental.implementation.RentalSummaryReader;
import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RentalQueryService implements RentalQueryUseCase {

    private final RentalSummaryReader rentalSummaryReader;
    private final RentalCalendarReader rentalCalendarReader;

    @Override
    public RentalSummaryResponse getSummary(Long userId, YearMonth month, Long propertyId, int trendMonths) {
        return rentalSummaryReader.getSummary(userId, month, propertyId, trendMonths);
    }

    /** 달력 조회를 읽기 전용 트랜잭션 안에서 업무 조회 단계에 위임한다. */
    @Override
    public RentalCalendarResponse getCalendar(Long userId, YearMonth month, Long propertyId) {
        return rentalCalendarReader.getCalendar(userId, month, propertyId);
    }
}
