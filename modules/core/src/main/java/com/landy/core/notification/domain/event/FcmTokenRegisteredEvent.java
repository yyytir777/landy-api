package com.landy.core.notification.domain.event;

import com.landy.core.notification.domain.type.Platform;

public record FcmTokenRegisteredEvent(String token, Platform platform) {}
