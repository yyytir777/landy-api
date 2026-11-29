package com.landy.core.rental.contract.implementation.pdf;

import java.time.LocalDate;

import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

public final class ContractPdfSamples {
    public static ContractPdfRequest full() {
        return full(ExternalBillingTiming.PREPAID);
    }

    public static ContractPdfRequest full(ExternalBillingTiming timing) {
        return new ContractPdfRequest(
                "rental-v2",
                "010-1234-5678",
                "김임차",
                "010-2345-6789",
                "서울특별시 강남구 테헤란로 123",
                "301호",
                100000000L,
                500000L,
                100000L,
                25,
                ExternalBillingCycle.MONTHLY,
                timing,
                LocalDate.of(2026, 10, 6),
                LocalDate.of(2028, 10, 5));
    }

    public static ContractPdfRequest withTenantName(String name) {
        ContractPdfRequest r = full();
        return new ContractPdfRequest(
                r.templateVersion(),
                r.landlordPhone(),
                name,
                r.tenantPhone(),
                r.propertyAddress(),
                r.roomName(),
                r.deposit(),
                r.rentPrice(),
                r.managementFee(),
                r.paymentDay(),
                r.rentBillingCycle(),
                r.billingTiming(),
                r.startDate(),
                r.endDate());
    }
}
