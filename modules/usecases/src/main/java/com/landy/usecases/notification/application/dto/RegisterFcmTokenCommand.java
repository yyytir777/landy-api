package com.landy.usecases.notification.application.dto;

import com.landy.usecases.notification.application.type.ExternalPlatform;

public record RegisterFcmTokenCommand(String token, ExternalPlatform platform) {}
