package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminUpdateAlimtalkEnabledCommand;

/**
 * 임대인이 {@code PATCH /v1/me/notification}으로 바꾸는 세입자 알림톡 토글을 운영자가 지원 목적으로 대신
 * 바꾸는 요청이다. 기본값은 켜짐이며, 실제 발송은 임차인별 설정(기본 꺼짐)이 결정한다.
 */
public record AdminUpdateAlimtalkEnabledRequest(@NotNull Boolean alimtalkEnabled) {

    public AdminUpdateAlimtalkEnabledCommand toCommand() {
        return new AdminUpdateAlimtalkEnabledCommand(alimtalkEnabled);
    }
}
