package com.landy.core.rental.property.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;

/** HTTP 응답 형태와 분리한 건물 수납 통계 계산 결과. */
public record PropertySummaryCalculation(
        Long propertyId,
        String billingMonth,
        LocalDateTime calculatedAt,
        Amounts totals,
        List<TenantSummary> tenantSummaries) {

    public record Amounts(
            long depositTotalAmount,
            long totalAmount,
            long paidAmount,
            long unpaidAmount,
            long scheduledAmount,
            long overdueAmount) {

        public static Amounts empty() {
            return new Amounts(0L, 0L, 0L, 0L, 0L, 0L);
        }

        public static Amounts of(
                long depositTotalAmount,
                long totalAmount,
                long paidAmount,
                long unpaidAmount,
                long scheduledAmount,
                long overdueAmount) {
            return new Amounts(
                    depositTotalAmount, totalAmount, paidAmount, unpaidAmount, scheduledAmount, overdueAmount);
        }

        public Amounts plus(Amounts other) {
            return new Amounts(
                    depositTotalAmount + other.depositTotalAmount,
                    totalAmount + other.totalAmount,
                    paidAmount + other.paidAmount,
                    unpaidAmount + other.unpaidAmount,
                    scheduledAmount + other.scheduledAmount,
                    overdueAmount + other.overdueAmount);
        }
    }

    public record TenantSummary(
            Long tenantId,
            Long propertyId,
            Long roomId,
            String name,
            TenantCollectionStatus status,
            Long overdueAmount,
            Long outstandingAmount,
            Integer paymentDay,
            /**
             * 기존 DTO에는 paymentDay만 있었고, 이 필드는 귀속월 대비 납부월을 정한다.
             * PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달이며 paymentDay와 결합해 paymentDueDate를 계산한다.
             */
            BillingTiming billingTiming,
            /** 임대료 청구 주기다. ONE_TIME의 rentAmount는 계약 총액이며 totalMonthlyCharge는 선택 월의 실제 청구액이다. */
            BillingCycle rentBillingCycle,
            LocalDate paymentDueDate,
            Integer overdueDays,
            Long rentAmount,
            Long maintenanceFee,
            Long totalMonthlyCharge,
            ContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber) {}
}
