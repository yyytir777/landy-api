package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

public record TenantSummaryResponse(
        Long tenantId,
        /** 임대료가 귀속되는 월이며 선불·후불과 무관하게 요청한 월을 그대로 계산한다. */
        String billingMonth,
        LocalDateTime calculatedAt,
        ExternalTenantCollectionStatus status,
        Long depositAmount,
        /** 이 귀속월에 청구되는 임대료다. 기간 일시납의 시작월 이후은 0이다. */
        Long rentAmount,
        /** 이 귀속월에 청구되는 관리비다. */
        Long maintenanceFee,
        Long totalMonthlyCharge,
        Integer paymentDay,
        /**
         * 기존 DTO에는 paymentDay만 있었고, 이 필드는 귀속월 대비 납부월을 정한다.
         * PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달이며 paymentDay와 결합해 paymentDueDate를 계산한다.
         */
        ExternalBillingTiming billingTiming,
        /** 기존 DTO에 추가된 임대료 청구 주기다. ONE_TIME이면 rentAmount가 시작월에만 채워진다. */
        ExternalBillingCycle rentBillingCycle,
        LocalDate paymentDueDate,
        Long paidAmount,
        Long remainingAmount,
        Long statusAmount) {}
