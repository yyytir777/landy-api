package com.landy.core.user.implementation;

import com.landy.core.user.domain.entity.User;
import com.landy.usecases.user.application.dto.UserNotificationSettingsResponse;
import com.landy.usecases.user.application.dto.UserResponse;
import com.landy.usecases.user.application.type.ExternalUserStatus;

/** 이미 조회된 사용자 상태를 공개 응답 값으로 변환하며 조회·이벤트 발행은 하지 않는다. */
public final class UserResponseMapper {

    private UserResponseMapper() {}

    /** 사용자 엔티티의 검증된 상태와 알림 설정을 본인 정보 응답에 담는다. */
    public static UserResponse toUserResponse(User user) {
        ExternalUserStatus status = UserContractMapper.toContract(user.getUserStatus());
        return UserResponse.of(
                user.getUserId(),
                user.getPhone(),
                user.getEmail(),
                status,
                user.isPhoneVerified(),
                user.getNotifyDue(),
                user.getNotifyOverdue(),
                user.isAlimtalkEnabled(),
                user.getCreatedAt());
    }

    /** 부분 수정 또는 조회가 끝난 사용자의 현재 알림 스위치를 응답한다. */
    public static UserNotificationSettingsResponse toNotificationSettingsResponse(User user) {
        return UserNotificationSettingsResponse.of(
                user.getNotifyDue(),
                user.getNotifyOverdue(),
                user.getNotifyContractExpiry(),
                user.getNotifyContractStart(),
                user.isAlimtalkEnabled());
    }
}
