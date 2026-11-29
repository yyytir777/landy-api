package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.admin.application.readmodel.AdminPaymentIdentity;
import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.type.AdminPaymentSource;

public record AdminPaymentSummary(
        Long paymentId,
        Long userId,
        Long tenantId,
        LocalDate billingMonth,
        LocalDate paidAt,
        Long amount,
        AdminPaymentSource paymentSource,
        LocalDateTime updatedAt,
        Long propertyId,
        String propertyName,
        String tenantName,
        String roomNumber,
        String userEmail) {

    /** 기존 납부 DTO 생성자 계약을 유지한다. */
    public AdminPaymentSummary(
            Long paymentId,
            Long userId,
            Long tenantId,
            LocalDate billingMonth,
            LocalDate paidAt,
            Long amount,
            AdminPaymentSource paymentSource,
            LocalDateTime updatedAt) {
        this(
                paymentId,
                userId,
                tenantId,
                billingMonth,
                paidAt,
                amount,
                paymentSource,
                updatedAt,
                null,
                null,
                null,
                null,
                null);
    }

    public static AdminPaymentSummary from(AdminPayment payment) {
        return new AdminPaymentSummary(
                payment.getPaymentId(),
                payment.getUserId(),
                payment.getTenantId(),
                payment.getBillingMonth(),
                payment.getPaidAt(),
                payment.getAmount(),
                payment.getPaymentSource(),
                payment.getUpdatedAt());
    }

    public static AdminPaymentSummary from(AdminPayment payment, AdminPaymentIdentity identity) {
        if (identity == null) return from(payment);
        return new AdminPaymentSummary(
                payment.getPaymentId(),
                payment.getUserId(),
                payment.getTenantId(),
                payment.getBillingMonth(),
                payment.getPaidAt(),
                payment.getAmount(),
                payment.getPaymentSource(),
                payment.getUpdatedAt(),
                identity.propertyId(),
                identity.propertyName(),
                identity.tenantName(),
                identity.roomNumber(),
                identity.userEmail());
    }
}
