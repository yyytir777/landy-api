package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.application.Masking;
import com.landy.admin.application.readmodel.AdminUserFcmTokenRow;
import com.landy.admin.domain.type.AdminPlatform;

public record AdminUserFcmTokenSummary(
        Long fcmTokenId,
        Long userId,
        String value,
        AdminPlatform platform,
        Boolean silentWakeupSubscribed,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static AdminUserFcmTokenSummary from(AdminUserFcmTokenRow token) {
        return new AdminUserFcmTokenSummary(
                token.fcmTokenId(),
                token.userId(),
                Masking.token(token.value()),
                token.platform(),
                token.silentWakeupSubscribed(),
                token.createdAt(),
                token.updatedAt());
    }
}
