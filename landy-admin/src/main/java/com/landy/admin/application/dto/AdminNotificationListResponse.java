package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminNotificationListResponse(
        List<AdminNotificationSummary> notifications, int page, int size, long totalElements) {

    public static AdminNotificationListResponse from(Page<AdminNotificationSummary> result) {
        return new AdminNotificationListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
