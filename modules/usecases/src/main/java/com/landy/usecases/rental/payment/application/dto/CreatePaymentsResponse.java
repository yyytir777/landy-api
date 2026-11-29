package com.landy.usecases.rental.payment.application.dto;

import java.util.List;

public record CreatePaymentsResponse(List<PaymentResponse> items) {

    public CreatePaymentsResponse {
        items = List.copyOf(items);
    }
}
