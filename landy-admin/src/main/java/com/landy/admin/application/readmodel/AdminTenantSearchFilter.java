package com.landy.admin.application.readmodel;

import java.time.LocalDate;

import com.landy.admin.domain.type.AdminContractType;

/** 전역·사용자별·건물별 임차인 목록에 공통 적용하는 관리자 조회 조건이다. 날짜는 기존 정확 일치 조건이다. */
public record AdminTenantSearchFilter(
        Long userId,
        Long tenantId,
        Long propertyId,
        String keyword,
        AdminContractType contractType,
        AdminContractStatus contractStatus,
        Boolean notifyEnabled,
        LocalDate startDate,
        LocalDate endDate) {}
