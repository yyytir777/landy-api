package com.landy.usecases.rental.payment.application.dto;

import java.util.List;

public record PaymentSettlementResponse(List<PaymentResponse> items) {}
