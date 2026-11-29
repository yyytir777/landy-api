package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.type.AdminNotificationType;

public record AdminNotificationSummary(
        Long notificationId,
        Long userId,
        Long tenantId,
        AdminNotificationType type,
        Boolean isRead,
        String title,
        LocalDate targetDate,
        LocalDateTime createdAt,
        String userEmail,
        String userPhone,
        String tenantName,
        String tenantPhone,
        String propertyName,
        String roomNumber,
        String content,
        LocalDateTime sentAt) {

    public AdminNotificationSummary(
            Long notificationId,
            Long userId,
            Long tenantId,
            AdminNotificationType type,
            Boolean isRead,
            String title,
            LocalDate targetDate,
            LocalDateTime createdAt) {
        this(
                notificationId,
                userId,
                tenantId,
                type,
                isRead,
                title,
                targetDate,
                createdAt,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static AdminNotificationSummary from(AdminNotification n) {
        return new AdminNotificationSummary(
                n.getNotificationId(),
                n.getUserId(),
                n.getTenantId(),
                n.getType(),
                n.getIsRead(),
                n.getTitle(),
                n.getTargetDate(),
                n.getCreatedAt(),
                null,
                null,
                null,
                null,
                null,
                null,
                n.getContent(),
                n.getSentAt());
    }
}
