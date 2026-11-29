package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/** 귀속월의 청구 정책과 현재 납부액으로 계산한 수납 현황이다. */
public record TenantBillingSummary(
        long rentAmount,
        long maintenanceFee,
        long totalMonthlyCharge,
        long paidAmount,
        long remainingAmount,
        LocalDate paymentDueDate,
        ExternalTenantCollectionStatus status) {

    public static TenantBillingSummary of(
            long rentAmount,
            long maintenanceFee,
            long totalMonthlyCharge,
            long paidAmount,
            long remainingAmount,
            LocalDate paymentDueDate,
            ExternalTenantCollectionStatus status) {
        return new TenantBillingSummary(
                rentAmount, maintenanceFee, totalMonthlyCharge, paidAmount, remainingAmount, paymentDueDate, status);
    }
}
