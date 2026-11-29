package com.landy.core.notification.application.dto;

/** silent wakeup 토픽 구독/해제 결과. 벤더 응답을 어댑터가 실패 건수로 변환해 담는다. */
public record TopicSubscriptionResult(int failureCount) {

    public boolean hasFailure() {
        return failureCount > 0;
    }
}
