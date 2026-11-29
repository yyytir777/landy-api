package com.landy.core.rental.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingPolicyTimeline;
import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.application.readmodel.TenantBillingHistoryData;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.implementation.TenantResponseMapper;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse.Event;
import com.landy.usecases.rental.application.type.RentalCalendarEventType;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingSummary;

/** 실제 납부 예정월과 만기월의 일정을 현재 원장 상태로 계산한다. */
@Component
@RequiredArgsConstructor
public class RentalCalendarReader {

    private final TenantRepository tenantRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final RoomNameResolver roomNameResolver;
    private final PropertyRepository propertyRepository;
    private final Clock clock;

    /** 선택한 실제 일정월의 납부 예정·만기 일정을 현재 원장으로 계산해, 이후 납부도 원래 귀속월의 상태에 반영한다. */
    public RentalCalendarResponse getCalendar(Long userId, YearMonth month, Long propertyId) {
        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        if (propertyId != null) {
            validatePropertyOwner(userId, propertyId);
        }
        List<Tenant> tenants = propertyId == null
                ? tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId)
                : tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(
                        userId, propertyId);
        LocalDate from = month.minusMonths(1).atDay(1);
        LocalDate to = month.atEndOfMonth();
        // 마지막 후불 회차는 계약 종료 다음 달에도 납부 예정일이 있으므로 이전 귀속월까지 포함한다.
        List<Tenant> candidates = tenants.stream()
                .filter(tenant -> !tenant.getStartDate().isAfter(to)
                        && (tenant.getEndDate() == null || !tenant.getEndDate().isBefore(from)))
                .toList();
        Map<Long, TenantBillingHistoryData> histories =
                tenantBillingDataLoader.loadHistories(userId, candidates, from, to);
        List<Long> roomIds =
                candidates.stream().map(Tenant::getRoomId).distinct().toList();
        Map<Long, String> roomNames = roomNameResolver.resolveAll(roomIds);
        List<Event> items = new ArrayList<>();

        for (Tenant tenant : candidates) {
            TenantBillingHistoryData history = histories.get(tenant.getTenantId());
            String roomNumber = roomNames.get(tenant.getRoomId());
            for (YearMonth billingMonth : List.of(month.minusMonths(1), month)) {
                if (BillingPolicyTimeline.findEffective(history.account().policies(), billingMonth)
                        .isEmpty()) {
                    continue;
                }
                // 선택월은 일정 위치만 정한다. 이후에 받은 납부도 원래 귀속월의 현재 상태에 반영한다.
                long recordedAmount = history.account().payments().containsKey(billingMonth)
                        ? history.account().payments().get(billingMonth).amount()
                        : 0L;
                BillingSettlement settlement = BillingSettlement.of(
                        history.account().contract(),
                        history.account().policies(),
                        billingMonth,
                        recordedAmount,
                        calculatedAt.toLocalDate());
                if (settlement.isBillable()
                        && YearMonth.from(settlement.dueDate()).equals(month)) {
                    TenantBillingSummary billing = TenantResponseMapper.toTenantBillingSummary(settlement);
                    items.add(Event.of(
                            RentalCalendarEventType.PAYMENT_DUE,
                            settlement.dueDate(),
                            tenant.getTenantId(),
                            tenant.getPropertyId(),
                            roomNumber,
                            tenant.getName(),
                            billingMonth,
                            billing));
                }
            }
            if (tenant.getEndDate() != null
                    && YearMonth.from(tenant.getEndDate()).equals(month)) {
                items.add(Event.of(
                        RentalCalendarEventType.CONTRACT_END,
                        tenant.getEndDate(),
                        tenant.getTenantId(),
                        tenant.getPropertyId(),
                        roomNumber,
                        tenant.getName(),
                        null,
                        null));
            }
        }
        items.sort(Comparator.comparing(Event::eventDate)
                .thenComparingInt(event -> event.eventType() == RentalCalendarEventType.PAYMENT_DUE ? 0 : 1)
                .thenComparing(Event::tenantId)
                .thenComparing(Event::billingMonth, Comparator.nullsLast(Comparator.naturalOrder())));
        return RentalCalendarResponse.of(month, propertyId, calculatedAt, List.copyOf(items));
    }

    /** 달력의 명시 건물 조회는 활성 건물만 허용한다. 삭제 건물도 허용하는 수익 조회와 검증을 구분한다. */
    private void validatePropertyOwner(Long userId, Long propertyId) {
        if (propertyId <= 0) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        Property property = propertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }
}
