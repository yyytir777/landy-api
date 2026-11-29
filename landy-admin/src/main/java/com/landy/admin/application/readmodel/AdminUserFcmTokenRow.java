package com.landy.admin.application.readmodel;

import java.time.LocalDateTime;

import com.landy.admin.domain.type.AdminPlatform;

/** 사용자 상세의 기기 토큰 목록이 fcm_tokens에서 읽는 행이다. 토큰 값은 응답에서 마스킹한다. */
public record AdminUserFcmTokenRow(
        Long fcmTokenId,
        Long userId,
        String value,
        AdminPlatform platform,
        Boolean silentWakeupSubscribed,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
