package com.landy.admin.presentation.dto;

import java.util.List;

import com.landy.admin.application.dto.AdminUserTenantListResponse;

/** 관리자 계약 목록의 HTTP 변환 결과다. */
public record AdminUserTenantListHttpResponse(
        List<AdminUserTenantSummaryHttpResponse> tenants, int page, int size, long totalElements) {

    public static AdminUserTenantListHttpResponse from(AdminUserTenantListResponse value) {
        return new AdminUserTenantListHttpResponse(
                value.tenants().stream()
                        .map(AdminUserTenantSummaryHttpResponse::from)
                        .toList(),
                value.page(),
                value.size(),
                value.totalElements());
    }
}
