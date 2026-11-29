package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.util.List;

public record AdminPaymentDuplicateGroup(
        Long tenantId,
        LocalDate billingMonth,
        long count,
        List<Long> paymentIds,
        String tenantName,
        String roomNumber,
        Long propertyId,
        String propertyName,
        Long userId,
        String userEmail) {

    /** 기존 그룹 필드와 생성 계약을 유지한다. */
    public AdminPaymentDuplicateGroup(Long tenantId, LocalDate billingMonth, long count, List<Long> paymentIds) {
        this(tenantId, billingMonth, count, paymentIds, null, null, null, null, null, null);
    }
}
