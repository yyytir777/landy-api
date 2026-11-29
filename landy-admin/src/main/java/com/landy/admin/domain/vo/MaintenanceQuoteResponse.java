package com.landy.admin.domain.vo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;

/**
 * 운영자가 입력한 업체 회신 전체다. 정정 이력의 변경 전후 JSONB도 이 구성 요소 이름으로 저장하므로 이름을 바꾸지 않는다.
 */
public record MaintenanceQuoteResponse(
        AdminMaintenanceQuoteStatus status,
        AdminMaintenanceQuoteType quoteType,
        LocalDateTime respondedAt,
        Long minAmount,
        Long maxAmount,
        Boolean travelFeeIncluded,
        Long travelFeeMin,
        Long travelFeeMax,
        Boolean materialsFeeIncluded,
        Long materialsFeeMin,
        Long materialsFeeMax,
        List<LocalDate> availableDates,
        String conditions,
        String declineReason,
        String operatorNote) {

    public MaintenanceQuoteResponse {
        respondedAt = AdminMaintenanceValidation.normalizeTime(respondedAt);
        AdminMaintenanceValidation.require(respondedAt != null);
        AdminMaintenanceValidation.length(conditions, 5000);
        AdminMaintenanceValidation.length(operatorNote, 5000);
        AdminMaintenanceValidation.length(declineReason, 1000);
        availableDates = availableDates == null ? List.of() : availableDates;
        AdminMaintenanceValidation.require(
                availableDates.size() <= 30 && availableDates.stream().noneMatch(java.util.Objects::isNull));
        availableDates = availableDates.stream().distinct().sorted().toList();
        if (status == AdminMaintenanceQuoteStatus.DECLINED) {
            AdminMaintenanceValidation.required(declineReason);
            AdminMaintenanceValidation.require(quoteType == null
                    && minAmount == null
                    && maxAmount == null
                    && travelFeeIncluded == null
                    && travelFeeMin == null
                    && travelFeeMax == null
                    && materialsFeeIncluded == null
                    && materialsFeeMin == null
                    && materialsFeeMax == null
                    && availableDates.isEmpty());
        } else {
            AdminMaintenanceValidation.require(
                    status == AdminMaintenanceQuoteStatus.RECEIVED && quoteType != null && declineReason == null);
            if (quoteType == AdminMaintenanceQuoteType.RANGE) range(minAmount, maxAmount);
            else AdminMaintenanceValidation.require(minAmount == null && maxAmount == null);
            fee(travelFeeIncluded, travelFeeMin, travelFeeMax);
            fee(materialsFeeIncluded, materialsFeeMin, materialsFeeMax);
        }
    }

    /** 금액 범위는 0 이상 1조 이하이고 최소가 최대를 넘지 않아야 한다. */
    private static void range(Long min, Long max) {
        AdminMaintenanceValidation.require(
                min != null && max != null && min >= 0 && min <= max && max <= 1_000_000_000_000L);
    }

    /** 별도 비용이 확인된 경우에만 범위를 받고, 포함이거나 미확인이면 금액을 비운다. */
    private static void fee(Boolean included, Long min, Long max) {
        if (Boolean.FALSE.equals(included)) range(min, max);
        else AdminMaintenanceValidation.require(min == null && max == null);
    }
}
