package com.landy.admin.application.dto;

public record AdminUpdateReleasePolicyCommand(
        Integer latestBuildNumber,
        String latestVersion,
        Integer minSupportedBuildNumber,
        String storeUrl,
        String forceUpdateTitle,
        String forceUpdateMessage,
        String softUpdateTitle,
        String softUpdateMessage) {}
