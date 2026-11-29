package com.landy.core.bootstrap.domain.type;

import java.util.Optional;

public enum AppPlatform {
    ANDROID,
    IOS;

    public static Optional<AppPlatform> from(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (AppPlatform platform : values()) {
            if (platform.name().equalsIgnoreCase(value.trim())) {
                return Optional.of(platform);
            }
        }
        return Optional.empty();
    }
}
