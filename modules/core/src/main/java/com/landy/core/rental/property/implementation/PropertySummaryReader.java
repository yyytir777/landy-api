package com.landy.core.rental.property.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.application.dto.PropertySummaryCalculation;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;

/** 건물의 월별 수납 금액과 임차인별 상태를 하나의 정책으로 계산한다. */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class PropertySummaryReader {

    private final PropertyRepository propertyRepository;
    private final TenantRepository tenantRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final PropertySummaryCalculator propertySummaryCalculator;
    private final RoomNameResolver roomNameResolver;
    private final Clock clock;

    /** 공개 응답 계약에 맞춰 계산 결과를 임차인 중심 요약으로 조립한다. */
    public PropertySummaryResponse getPropertySummary(Long userId, Long propertyId, YearMonth billingMonth) {
        PropertySummaryCalculation calculation = calculatePropertySummary(userId, propertyId, billingMonth);
        List<Long> roomIds = calculation.tenantSummaries().stream()
                .map(PropertySummaryCalculation.TenantSummary::roomId)
                .toList();
        Map<Long, String> roomNames = roomNameResolver.resolveAll(roomIds);
        PropertySummaryCalculation.Amounts totals = calculation.totals();
        List<PropertyTenantSummary> tenantSummaries = calculation.tenantSummaries().stream()
                .map(summary ->
                        PropertyResponseMapper.toPropertyTenantSummary(summary, roomNames.get(summary.roomId())))
                .toList();

        return new PropertySummaryResponse(
                calculation.propertyId(),
                calculation.billingMonth(),
                calculation.calculatedAt(),
                totals.depositTotalAmount(),
                totals.totalAmount(),
                totals.paidAmount(),
                totals.unpaidAmount(),
                totals.scheduledAmount(),
                totals.overdueAmount(),
                tenantSummaries);
    }

    /** 소유권과 원천을 한 번 확인한 뒤 공통의 순수 수납 계산을 호출한다. */
    private PropertySummaryCalculation calculatePropertySummary(Long userId, Long propertyId, YearMonth billingMonth) {
        validatePropertyOwnership(userId, propertyId);
        List<Tenant> tenants =
                tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId, propertyId);
        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        Map<Long, BillingData> billingDataByTenant = tenantBillingDataLoader.loadThrough(userId, tenants, billingMonth);
        return propertySummaryCalculator.calculate(
                propertyId, tenants, billingMonth, calculatedAt, billingDataByTenant);
    }

    /** 집계 전에 건물의 활성 상태와 소유권을 확인하여 다른 임대인의 수납·보증금 정보가 노출되지 않게 한다. */
    private void validatePropertyOwnership(Long userId, Long propertyId) {
        Property property = propertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }
}
