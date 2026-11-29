package com.landy.core.subscription.implementation.sync;

import java.time.Duration;

/** 공급자 본문·URL·식별자를 exception/log로 전달하지 않는다. */
public final class SubscriptionVerificationException extends RuntimeException {

    private final String code;
    private final Duration retryAfter;

    public SubscriptionVerificationException(String code) {
        this(code, null);
    }

    public SubscriptionVerificationException(String code, Duration retryAfter) {
        super(code);
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public String code() {
        return code;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
