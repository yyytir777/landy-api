package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;

public record AdminUserDetail(
        Long userId,
        String email,
        String phone,
        AdminOAuthProvider provider,
        Boolean notifyDue,
        Boolean notifyOverdue,
        Boolean notifyContractExpiry,
        Boolean notifyContractStart,
        /**
         * 이 계정의 세입자 알림톡 토글이다(기본 켜짐). 임대인이 받는 푸시 설정과는 수신자가 다르다.
         *
         * <p>임대인이 설정 화면에서 직접 바꾸고, 운영자는 지원 목적으로 대신 바꾼다. 켜져 있어도 임차인별
         * 설정(기본 꺼짐)을 따로 켜야 실제로 나간다.
         */
        Boolean alimtalkEnabled,
        AdminUserStatus status,
        UserRole role,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime deletedAt) {

    public static AdminUserDetail from(AdminUserAccount user) {
        return new AdminUserDetail(
                user.getUserId(),
                user.getEmail(),
                user.getPhone(),
                user.getProvider(),
                user.getNotifyDue(),
                user.getNotifyOverdue(),
                user.getNotifyContractExpiry(),
                user.getNotifyContractStart(),
                user.isAlimtalkEnabled(),
                user.getUserStatus(),
                user.getRole(),
                user.getCreatedAt(),
                user.getUpdatedAt(),
                user.getDeletedAt());
    }
}
