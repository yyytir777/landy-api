package com.landy.core.fixture;

import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.type.Platform;

public final class FcmTokenFixture {

    private FcmTokenFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long fcmTokenId;
        private Long userId = 1L;
        private String value = "token-1";
        private Platform platform = Platform.ANDROID;

        private Builder() {}

        public Builder fcmTokenId(Long fcmTokenId) {
            this.fcmTokenId = fcmTokenId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder value(String value) {
            this.value = value;
            return this;
        }

        public Builder platform(Platform platform) {
            this.platform = platform;
            return this;
        }

        public FcmToken build() {
            FcmToken fcmToken = FcmToken.builder()
                    .userId(userId)
                    .value(value)
                    .platform(platform)
                    .build();
            FixtureReflectionSupport.setField(fcmToken, "fcmTokenId", fcmTokenId);
            return fcmToken;
        }
    }
}
