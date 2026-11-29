package com.landy.core.bootstrap.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.landy.core.bootstrap.domain.type.AppChannel;
import com.landy.core.bootstrap.domain.type.AppPlatform;
import com.landy.core.bootstrap.domain.type.AppUpdateType;

class AppReleasePolicyTest {

    @Test
    void resolveUpdateTypeReturnsForceBelowMinSupported() {
        AppReleasePolicy policy = policy(15, 13);

        assertThat(policy.resolveUpdateType(12)).isEqualTo(AppUpdateType.FORCE);
    }

    @Test
    void resolveUpdateTypeReturnsSoftBetweenMinAndLatest() {
        AppReleasePolicy policy = policy(15, 13);

        assertThat(policy.resolveUpdateType(13)).isEqualTo(AppUpdateType.SOFT);
        assertThat(policy.resolveUpdateType(14)).isEqualTo(AppUpdateType.SOFT);
    }

    @Test
    void resolveUpdateTypeReturnsNoneAtOrAboveLatest() {
        AppReleasePolicy policy = policy(15, 13);

        assertThat(policy.resolveUpdateType(15)).isEqualTo(AppUpdateType.NONE);
        assertThat(policy.resolveUpdateType(16)).isEqualTo(AppUpdateType.NONE);
    }

    private AppReleasePolicy policy(int latest, int min) {
        return AppReleasePolicy.builder()
                .platform(AppPlatform.ANDROID)
                .channel(AppChannel.PRODUCTION)
                .latestBuildNumber(latest)
                .latestVersion("1.0.5")
                .minSupportedBuildNumber(min)
                .storeUrl("https://play.google.com/store/apps/details?id=com.landy.app")
                .forceUpdateTitle("업데이트가 필요해요")
                .forceUpdateMessage("안정적인 사용을 위해 최신 버전으로 업데이트해주세요.")
                .softUpdateTitle("새 버전이 나왔어요")
                .softUpdateMessage("더 나은 사용을 위해 업데이트를 권장해요.")
                .build();
    }
}
