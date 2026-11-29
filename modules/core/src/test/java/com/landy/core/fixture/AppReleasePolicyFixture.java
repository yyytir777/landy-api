package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.bootstrap.domain.entity.AppReleasePolicy;
import com.landy.core.bootstrap.domain.type.AppChannel;
import com.landy.core.bootstrap.domain.type.AppPlatform;

public final class AppReleasePolicyFixture {

    private AppReleasePolicyFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private AppPlatform platform = AppPlatform.ANDROID;
        private AppChannel channel = AppChannel.PRODUCTION;
        private Integer latestBuildNumber = 15;
        private Integer minSupportedBuildNumber = 13;
        private String storeUrl = "https://play.google.com/store/apps/details?id=com.landy.app";
        private String forceUpdateTitle = "업데이트가 필요해요";
        private String forceUpdateMessage = "안정적인 사용을 위해 최신 버전으로 업데이트해주세요.";
        private String softUpdateTitle = "새 버전이 나왔어요";
        private String softUpdateMessage = "더 나은 사용을 위해 업데이트를 권장해요.";
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder platform(AppPlatform platform) {
            this.platform = platform;
            return this;
        }

        public Builder channel(AppChannel channel) {
            this.channel = channel;
            return this;
        }

        public Builder latestBuildNumber(Integer latestBuildNumber) {
            this.latestBuildNumber = latestBuildNumber;
            return this;
        }

        public Builder minSupportedBuildNumber(Integer minSupportedBuildNumber) {
            this.minSupportedBuildNumber = minSupportedBuildNumber;
            return this;
        }

        public Builder storeUrl(String storeUrl) {
            this.storeUrl = storeUrl;
            return this;
        }

        public Builder deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }

        public AppReleasePolicy build() {
            AppReleasePolicy policy = AppReleasePolicy.builder()
                    .platform(platform)
                    .channel(channel)
                    .latestBuildNumber(latestBuildNumber)
                    .latestVersion("1.0.5")
                    .minSupportedBuildNumber(minSupportedBuildNumber)
                    .storeUrl(storeUrl)
                    .forceUpdateTitle(forceUpdateTitle)
                    .forceUpdateMessage(forceUpdateMessage)
                    .softUpdateTitle(softUpdateTitle)
                    .softUpdateMessage(softUpdateMessage)
                    .build();
            FixtureReflectionSupport.setField(policy, "deletedAt", deletedAt);
            return policy;
        }
    }
}
