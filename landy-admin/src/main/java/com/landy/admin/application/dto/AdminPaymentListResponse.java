package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminPaymentListResponse(List<AdminPaymentSummary> payments, int page, int size, long totalElements) {

    public static AdminPaymentListResponse from(Page<AdminPaymentSummary> result) {
        return new AdminPaymentListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
