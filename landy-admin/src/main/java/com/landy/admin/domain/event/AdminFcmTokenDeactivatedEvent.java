package com.landy.admin.domain.event;

import com.landy.admin.domain.type.AdminPlatform;

/** FCM 토큰을 비활성화한 뒤 같은 값의 활성 토큰이 없으면 silent wakeup 토픽 구독을 해제하라는 신호다. */
public record AdminFcmTokenDeactivatedEvent(String token, AdminPlatform platform) {}
