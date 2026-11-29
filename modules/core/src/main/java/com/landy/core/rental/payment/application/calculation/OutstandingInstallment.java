package com.landy.core.rental.payment.application.calculation;

import java.time.LocalDate;
import java.time.YearMonth;

import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;

public record OutstandingInstallment(
        YearMonth billingMonth,
        LocalDate dueDate,
        TenantCollectionStatus status,
        long rentAmount,
        long maintenanceAmount,
        long totalCharge,
        long paidAmount,
        long remainingAmount) {}
