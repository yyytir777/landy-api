package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.admin.application.Masking;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;

public record AdminOutboxSummary(
        Long notificationOutboxEventId,
        Long userId,
        Long notificationId,
        Long fcmTokenId,
        String tokenValue,
        AdminNotificationDeliveryStatus status,
        Integer attempts,
        LocalDateTime lastAttemptedAt,
        LocalDateTime sentAt,
        String lastErrorCode,
        String lastErrorMessage,
        LocalDateTime createdAt,
        String userEmail,
        String userPhone,
        String tenantName,
        String tenantPhone,
        String propertyName,
        String roomNumber,
        String notificationTitle,
        Long tenantId,
        LocalDate targetDate) {

    public AdminOutboxSummary(
            Long notificationOutboxEventId,
            Long userId,
            Long notificationId,
            Long fcmTokenId,
            String tokenValue,
            AdminNotificationDeliveryStatus status,
            Integer attempts,
            LocalDateTime lastAttemptedAt,
            LocalDateTime sentAt,
            String lastErrorCode,
            String lastErrorMessage,
            LocalDateTime createdAt) {
        this(
                notificationOutboxEventId,
                userId,
                notificationId,
                fcmTokenId,
                tokenValue,
                status,
                attempts,
                lastAttemptedAt,
                sentAt,
                lastErrorCode,
                lastErrorMessage,
                createdAt,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static AdminOutboxSummary from(AdminNotificationOutbox o) {
        return new AdminOutboxSummary(
                o.getNotificationOutboxEventId(),
                o.getUserId(),
                o.getNotificationId(),
                o.getFcmTokenId(),
                Masking.token(o.getTokenValue()),
                o.getStatus(),
                o.getAttempts(),
                o.getLastAttemptedAt(),
                o.getSentAt(),
                o.getLastErrorCode(),
                o.getLastErrorMessage(),
                o.getCreatedAt());
    }
}
