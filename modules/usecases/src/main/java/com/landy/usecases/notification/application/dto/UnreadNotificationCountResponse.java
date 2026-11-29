package com.landy.usecases.notification.application.dto;

public record UnreadNotificationCountResponse(long unreadCount) {

    public static UnreadNotificationCountResponse of(long unreadCount) {
        return new UnreadNotificationCountResponse(unreadCount);
    }
}
