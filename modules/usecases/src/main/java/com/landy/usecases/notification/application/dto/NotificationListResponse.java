package com.landy.usecases.notification.application.dto;

import java.util.List;

public record NotificationListResponse(List<NotificationResponse> items, int page, int size, boolean hasNext) {

    public static NotificationListResponse of(List<NotificationResponse> items, int page, int size, boolean hasNext) {
        return new NotificationListResponse(items, page, size, hasNext);
    }
}
