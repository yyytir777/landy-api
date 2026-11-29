package com.landy.usecases.rental.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import com.landy.usecases.rental.application.type.RentalCalendarEventType;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingSummary;

/** 실제 일정월의 납부 예정일과 계약 만기를 현재 납부 상태로 조회한 결과다. */
public record RentalCalendarResponse(YearMonth month, Long propertyId, LocalDateTime calculatedAt, List<Event> items) {

    public static RentalCalendarResponse of(
            YearMonth month, Long propertyId, LocalDateTime calculatedAt, List<Event> items) {
        return new RentalCalendarResponse(month, propertyId, calculatedAt, items);
    }

    public record Event(
            RentalCalendarEventType eventType,
            LocalDate eventDate,
            Long tenantId,
            Long propertyId,
            String roomNumber,
            String name,
            YearMonth billingMonth,
            TenantBillingSummary billing) {

        public static Event of(
                RentalCalendarEventType eventType,
                LocalDate eventDate,
                Long tenantId,
                Long propertyId,
                String roomNumber,
                String name,
                YearMonth billingMonth,
                TenantBillingSummary billing) {
            return new Event(eventType, eventDate, tenantId, propertyId, roomNumber, name, billingMonth, billing);
        }
    }
}
