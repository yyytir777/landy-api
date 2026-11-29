package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminUserFcmTokenListResponse(
        List<AdminUserFcmTokenSummary> fcmTokens, int page, int size, long totalElements) {

    public static AdminUserFcmTokenListResponse from(Page<AdminUserFcmTokenSummary> result) {
        return new AdminUserFcmTokenListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
