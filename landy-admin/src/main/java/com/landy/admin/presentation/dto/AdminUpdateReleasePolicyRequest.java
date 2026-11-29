package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminUpdateReleasePolicyCommand;

/** 플랫폼·채널은 정책의 식별자라 수정 대상이 아니다. */
public record AdminUpdateReleasePolicyRequest(
        @NotNull @Min(1) Integer latestBuildNumber,
        @NotBlank String latestVersion,
        @NotNull @Min(1) Integer minSupportedBuildNumber,
        @NotBlank String storeUrl,
        @NotBlank String forceUpdateTitle,
        @NotBlank String forceUpdateMessage,
        @NotBlank String softUpdateTitle,
        @NotBlank String softUpdateMessage) {

    public AdminUpdateReleasePolicyCommand toCommand() {
        return new AdminUpdateReleasePolicyCommand(
                latestBuildNumber,
                latestVersion,
                minSupportedBuildNumber,
                storeUrl,
                forceUpdateTitle,
                forceUpdateMessage,
                softUpdateTitle,
                softUpdateMessage);
    }
}
