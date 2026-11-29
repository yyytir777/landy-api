package com.landy.core.fixture;

import com.landy.core.notification.domain.entity.NotificationOutboxEvent;

public final class NotificationOutboxEventFixture {

    private NotificationOutboxEventFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long notificationOutboxEventId;
        private Long notificationId = 100L;
        private Long userId = 1L;
        private Long fcmTokenId = 201L;
        private String tokenValue = "token-1";
        private String payloadJson;

        private Builder() {}

        public Builder notificationOutboxEventId(Long notificationOutboxEventId) {
            this.notificationOutboxEventId = notificationOutboxEventId;
            return this;
        }

        public Builder notificationId(Long notificationId) {
            this.notificationId = notificationId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder fcmTokenId(Long fcmTokenId) {
            this.fcmTokenId = fcmTokenId;
            return this;
        }

        public Builder tokenValue(String tokenValue) {
            this.tokenValue = tokenValue;
            return this;
        }

        public Builder payloadJson(String payloadJson) {
            this.payloadJson = payloadJson;
            return this;
        }

        public NotificationOutboxEvent build() {
            NotificationOutboxEvent outbox = NotificationOutboxEvent.builder()
                    .notificationId(notificationId)
                    .userId(userId)
                    .fcmTokenId(fcmTokenId)
                    .tokenValue(tokenValue)
                    .payloadJson(payloadJson)
                    .build();
            FixtureReflectionSupport.setField(outbox, "notificationOutboxEventId", notificationOutboxEventId);
            return outbox;
        }
    }
}
