package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;

public record AdminReleasePolicySummary(
        Long appReleasePolicyId,
        AdminAppPlatform platform,
        AdminAppChannel channel,
        Integer latestBuildNumber,
        String latestVersion,
        Integer minSupportedBuildNumber,
        String storeUrl,
        String forceUpdateTitle,
        String forceUpdateMessage,
        String softUpdateTitle,
        String softUpdateMessage,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static AdminReleasePolicySummary from(AdminAppReleasePolicy policy) {
        return new AdminReleasePolicySummary(
                policy.getAppReleasePolicyId(),
                policy.getPlatform(),
                policy.getChannel(),
                policy.getLatestBuildNumber(),
                policy.getLatestVersion(),
                policy.getMinSupportedBuildNumber(),
                policy.getStoreUrl(),
                policy.getForceUpdateTitle(),
                policy.getForceUpdateMessage(),
                policy.getSoftUpdateTitle(),
                policy.getSoftUpdateMessage(),
                policy.getCreatedAt(),
                policy.getUpdatedAt());
    }
}
