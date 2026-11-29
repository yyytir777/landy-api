package com.landy.usecases.rental.payment.application.dto;

import java.util.List;

public record PaymentListResponse(List<PaymentResponse> items, int page, int size, boolean hasNext) {

    public static PaymentListResponse of(List<PaymentResponse> items, int page, int size, boolean hasNext) {
        return new PaymentListResponse(items, page, size, hasNext);
    }
}
