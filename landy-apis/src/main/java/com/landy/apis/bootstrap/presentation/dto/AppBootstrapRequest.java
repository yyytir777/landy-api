package com.landy.apis.bootstrap.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;

public record AppBootstrapRequest(
        @NotBlank String platform,
        String appVersion,
        @NotNull Integer buildNumber,
        String osVersion) {

    public AppBootstrapCommand toCommand() {
        return new AppBootstrapCommand(platform, appVersion, buildNumber, osVersion);
    }
}
