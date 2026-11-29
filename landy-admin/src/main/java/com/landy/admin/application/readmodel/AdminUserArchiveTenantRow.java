package com.landy.admin.application.readmodel;

import java.time.LocalDateTime;

/** 탈퇴 계정 소유의 보존 임차인과 동일 소유자·생성 cutoff 안에서 확인된 관계 표시정보다. */
public record AdminUserArchiveTenantRow(
        AdminUserTenantRow tenant,
        String roomNumber,
        String propertyName,
        String userEmail,
        LocalDateTime createdAt,
        LocalDateTime deletedAt) {}
