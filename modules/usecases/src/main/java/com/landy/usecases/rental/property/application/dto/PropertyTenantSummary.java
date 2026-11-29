package com.landy.usecases.rental.property.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

public record PropertyTenantSummary(
        Long tenantId,
        Long propertyId,
        String roomNumber,
        String name,
        ExternalTenantCollectionStatus status,
        Long overdueAmount,
        /** 선택 월까지 도래한 미수납 잔액이다. 미납과 장기 모두 부분 납부를 차감한 금액을 사용한다. */
        Long outstandingAmount,
        Integer paymentDay,
        /**
         * 기존 DTO에는 paymentDay만 있었고, 이 필드는 귀속월 대비 납부월을 정한다.
         * PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달이며 paymentDay와 결합해 paymentDueDate를 계산한다.
         */
        ExternalBillingTiming billingTiming,
        /** 임대료 청구 주기다. ONE_TIME의 rentAmount는 계약 총액이며 totalMonthlyCharge는 선택 월의 실제 청구액이다. */
        ExternalBillingCycle rentBillingCycle,
        LocalDate paymentDueDate,
        Integer overdueDays,
        Long rentAmount,
        Long maintenanceFee,
        /** 선택 월의 임대료·관리비 청구 합계다. 납부액을 차감하지 않으며 이월 연체액은 포함하지 않는다. */
        Long totalMonthlyCharge,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber) {

    public static PropertyTenantSummary of(
            Long tenantId,
            Long propertyId,
            String roomNumber,
            String name,
            ExternalTenantCollectionStatus status,
            Long overdueAmount,
            Long outstandingAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            ExternalBillingCycle rentBillingCycle,
            LocalDate paymentDueDate,
            Integer overdueDays,
            Long rentAmount,
            Long maintenanceFee,
            Long totalMonthlyCharge,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber) {
        return new PropertyTenantSummary(
                tenantId,
                propertyId,
                roomNumber,
                name,
                status,
                overdueAmount,
                outstandingAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle,
                paymentDueDate,
                overdueDays,
                rentAmount,
                maintenanceFee,
                totalMonthlyCharge,
                contractType,
                parkingEnabled,
                vehicleNumber);
    }
}
