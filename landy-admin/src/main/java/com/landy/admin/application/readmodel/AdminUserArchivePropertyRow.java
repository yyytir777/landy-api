package com.landy.admin.application.readmodel;

import java.time.LocalDateTime;

/** 탈퇴 계정의 생성 cutoff를 만족하는 현재 보존 건물과 보존 임차인 수다. */
public record AdminUserArchivePropertyRow(
        Long propertyId,
        String name,
        String address,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime deletedAt,
        Long retainedTenantCount) {}
