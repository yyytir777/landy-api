package com.landy.core.subscription.domain.type;

import java.util.Locale;

public enum SubscriptionEnvironment {
    PRODUCTION,
    SANDBOX;

    public String apiValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static SubscriptionEnvironment parse(String value) {
        if (value == null) throw new IllegalArgumentException("Missing subscription environment");
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
