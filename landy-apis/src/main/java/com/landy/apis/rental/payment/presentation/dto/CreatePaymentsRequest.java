package com.landy.apis.rental.payment.presentation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;

public record CreatePaymentsRequest(
        @NotNull @Size(min = 1, max = CreatePaymentsCommand.MAX_PAYMENT_COUNT) List<@NotNull @Valid CreatePaymentRequest> payments) {

    public CreatePaymentsCommand toCommand() {
        return new CreatePaymentsCommand(
                payments == null
                        ? null
                        : payments.stream()
                                .map(payment -> payment == null ? null : payment.toCommand())
                                .toList());
    }
}
