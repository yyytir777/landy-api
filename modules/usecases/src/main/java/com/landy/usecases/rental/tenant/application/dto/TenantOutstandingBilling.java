package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/**
 * 미정산으로 남은 한 청구 회차다. 금액은 현재 설정이 아니라 그 귀속월에 적용된 청구 정책 스냅샷이므로,
 * 이후 월세·관리비가 바뀌어도 과거 회차가 재해석되지 않는다.
 */
public record TenantOutstandingBilling(
        String billingMonth,
        LocalDate paymentDueDate,
        /** 이 회차 자체의 상태다. 납부 예정일이 지난 회차만 내려가므로 UNPAID 또는 OVERDUE다. */
        ExternalTenantCollectionStatus status,
        Long rentAmount,
        Long maintenanceFee,
        Long totalMonthlyCharge,
        Long paidAmount,
        Long remainingAmount,
        Integer overdueDays) {

    public static TenantOutstandingBilling of(
            String billingMonth,
            LocalDate paymentDueDate,
            ExternalTenantCollectionStatus status,
            Long rentAmount,
            Long maintenanceFee,
            Long totalMonthlyCharge,
            Long paidAmount,
            Long remainingAmount,
            Integer overdueDays) {
        return new TenantOutstandingBilling(
                billingMonth,
                paymentDueDate,
                status,
                rentAmount,
                maintenanceFee,
                totalMonthlyCharge,
                paidAmount,
                remainingAmount,
                overdueDays);
    }
}
