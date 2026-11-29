package com.landy.admin.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;

public record AdminUserSummary(
        Long userId,
        String email,
        String phone,
        AdminOAuthProvider provider,
        UserRole role,
        AdminUserStatus status,
        LocalDateTime createdAt,
        LocalDateTime deletedAt,
        List<AdminPlatform> fcmPlatforms) {

    public static AdminUserSummary from(AdminUserAccount user, List<AdminPlatform> fcmPlatforms) {
        return new AdminUserSummary(
                user.getUserId(),
                user.getEmail(),
                user.getPhone(),
                user.getProvider(),
                user.getRole(),
                user.getUserStatus(),
                user.getCreatedAt(),
                user.getDeletedAt(),
                fcmPlatforms);
    }
}
