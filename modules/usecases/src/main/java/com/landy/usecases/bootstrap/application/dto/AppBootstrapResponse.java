package com.landy.usecases.bootstrap.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record AppBootstrapResponse(AppUpdate appUpdate) {

    public static AppBootstrapResponse none() {
        return new AppBootstrapResponse(new AppUpdate("none", null, null, null, null, null, null, null));
    }

    public static AppBootstrapResponse of(AppUpdate appUpdate) {
        return new AppBootstrapResponse(appUpdate);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AppUpdate(
            String type,
            String reason,
            String latestVersion,
            Integer latestBuildNumber,
            Integer minSupportedBuildNumber,
            String storeUrl,
            String title,
            String message) {

        public static AppUpdate of(
                String type,
                String reason,
                String latestVersion,
                Integer latestBuildNumber,
                Integer minSupportedBuildNumber,
                String storeUrl,
                String title,
                String message) {
            return new AppUpdate(
                    type, reason, latestVersion, latestBuildNumber, minSupportedBuildNumber, storeUrl, title, message);
        }
    }
}
