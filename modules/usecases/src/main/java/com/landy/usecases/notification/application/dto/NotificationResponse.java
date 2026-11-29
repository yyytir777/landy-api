package com.landy.usecases.notification.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.usecases.notification.application.type.ExternalNotificationType;

public record NotificationResponse(
        Long notificationId,
        Long tenantId,
        String title,
        String content,
        ExternalNotificationType type,
        LocalDate targetDate,
        Integer daysAfterDueDate,
        @JsonProperty("isRead") Boolean isRead,
        LocalDateTime sentAt) {

    public static NotificationResponse of(
            Long notificationId,
            Long tenantId,
            String title,
            String content,
            ExternalNotificationType type,
            LocalDate targetDate,
            Integer daysAfterDueDate,
            Boolean isRead,
            LocalDateTime sentAt) {
        return new NotificationResponse(
                notificationId, tenantId, title, content, type, targetDate, daysAfterDueDate, isRead, sentAt);
    }
}
