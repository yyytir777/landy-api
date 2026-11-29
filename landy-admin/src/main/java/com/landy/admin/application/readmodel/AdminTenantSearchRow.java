package com.landy.admin.application.readmodel;

/** 임차인 검색 페이지와 같은 SQL에서 읽은 관계 식별 정보다. 삭제된 관계의 표시 정보는 null이다. */
public record AdminTenantSearchRow(
        AdminUserTenantRow tenant,
        String roomNumber,
        String propertyName,
        String userEmail,
        boolean dueAlimtalkEnabled) {}
