package com.landy.core.notification.domain.event;

import com.landy.core.notification.domain.type.Platform;

public record FcmTokenDeactivatedEvent(String token, Platform platform) {}
