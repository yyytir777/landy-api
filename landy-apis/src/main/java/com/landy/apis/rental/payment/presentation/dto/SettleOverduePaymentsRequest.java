package com.landy.apis.rental.payment.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;

import com.landy.usecases.rental.payment.application.dto.SettleOverduePaymentsCommand;

public record SettleOverduePaymentsRequest(
        @NotNull Long tenantId, @NotNull LocalDate paidAt) {

    public SettleOverduePaymentsCommand toCommand() {
        return new SettleOverduePaymentsCommand(tenantId, paidAt);
    }
}
