package com.landy.usecases.user.application.dto;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.usecases.user.application.type.ExternalUserStatus;

public record UserResponse(
        Long userId,
        String phone,
        @JsonProperty(required = true) String email,
        ExternalUserStatus userStatus,
        Boolean phoneVerified,
        Boolean notifyDue,
        Boolean notifyOverdue,
        /**
         * 이 계정의 세입자 알림톡 설정이다. {@code notifyDue}·{@code notifyOverdue}와 같이 부트스트랩 응답에
         * 함께 실어 준다. 변경은 {@code PATCH /v1/me/notification}이 한다.
         *
         * <p>꺼져 있으면 임차인별 설정을 켜도 아무것도 나가지 않는다.
         */
        Boolean alimtalkEnabled,
        LocalDateTime createdAt) {

    public static UserResponse of(
            Long userId,
            String phone,
            String email,
            ExternalUserStatus userStatus,
            Boolean phoneVerified,
            Boolean notifyDue,
            Boolean notifyOverdue,
            Boolean alimtalkEnabled,
            LocalDateTime createdAt) {
        return new UserResponse(
                userId, phone, email, userStatus, phoneVerified, notifyDue, notifyOverdue, alimtalkEnabled, createdAt);
    }
}
