package com.landy.core.rental.billing.domain;

import java.time.LocalDate;

import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;

/** 임대 대상 종류와 무관한 단일 청구 회차의 수납 상태 판정 규칙이다. */
public final class BillingCollectionStatusPolicy {

    private BillingCollectionStatusPolicy() {}

    public static TenantCollectionStatus determine(
            LocalDate today, LocalDate dueDate, LocalDate nextDueDate, long remainingAmount) {
        if (remainingAmount == 0L) {
            return TenantCollectionStatus.PAID;
        }
        if (!today.isAfter(dueDate)) {
            return TenantCollectionStatus.SCHEDULED;
        }
        return !today.isBefore(nextDueDate) ? TenantCollectionStatus.OVERDUE : TenantCollectionStatus.UNPAID;
    }
}
