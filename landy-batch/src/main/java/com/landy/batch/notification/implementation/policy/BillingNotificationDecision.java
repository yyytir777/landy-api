package com.landy.batch.notification.implementation.policy;

import java.time.LocalDate;

import com.landy.core.notification.domain.type.NotificationType;

public record BillingNotificationDecision(
        NotificationType type, LocalDate targetDate, Integer daysAfterDueDate, String title, String content) {}
