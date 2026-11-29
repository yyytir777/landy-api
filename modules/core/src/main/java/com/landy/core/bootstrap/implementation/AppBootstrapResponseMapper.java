package com.landy.core.bootstrap.implementation;

import com.landy.core.bootstrap.domain.entity.AppReleasePolicy;
import com.landy.core.bootstrap.domain.type.AppUpdateReason;
import com.landy.core.bootstrap.domain.type.AppUpdateType;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;

/** 판정된 업데이트 수준에 맞는 정책 문구를 공개 응답으로 변환한다. */
public final class AppBootstrapResponseMapper {

    private AppBootstrapResponseMapper() {}

    /** 업데이트가 없으면 최소 응답을, 강제·권장 업데이트에는 해당 이유와 정책 문구를 제공한다. */
    public static AppBootstrapResponse toBootstrapResponse(AppReleasePolicy policy, AppUpdateType type) {
        if (type == AppUpdateType.NONE) return AppBootstrapResponse.none();
        boolean force = type == AppUpdateType.FORCE;
        AppUpdateReason reason = force ? AppUpdateReason.MIN_VERSION_NOT_MET : AppUpdateReason.UPDATE_AVAILABLE;
        AppBootstrapResponse.AppUpdate appUpdate = AppBootstrapResponse.AppUpdate.of(
                type.name().toLowerCase(),
                reason.name(),
                policy.getLatestVersion(),
                policy.getLatestBuildNumber(),
                policy.getMinSupportedBuildNumber(),
                policy.getStoreUrl(),
                force ? policy.getForceUpdateTitle() : policy.getSoftUpdateTitle(),
                force ? policy.getForceUpdateMessage() : policy.getSoftUpdateMessage());
        return AppBootstrapResponse.of(appUpdate);
    }
}
