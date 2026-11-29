package com.landy.usecases.translation.application;

/** 단시간 계정 한도의 회복 시점. 화면에서 같은 메시지로 직접 재시도한다. */
public class TranslationRateLimitException extends RuntimeException {

    private final long retryAfterSeconds;

    public TranslationRateLimitException(long retryAfterSeconds) {
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
