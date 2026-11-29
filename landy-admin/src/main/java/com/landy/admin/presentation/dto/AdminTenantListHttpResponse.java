package com.landy.admin.presentation.dto;

import java.util.List;

import com.landy.admin.application.dto.AdminTenantListResponse;

/** 관리자 계약 목록의 HTTP 변환 결과다. */
public record AdminTenantListHttpResponse(
        List<AdminTenantSummaryHttpResponse> tenants, int page, int size, long totalElements) {

    public static AdminTenantListHttpResponse from(AdminTenantListResponse value) {
        return new AdminTenantListHttpResponse(
                value.tenants().stream()
                        .map(AdminTenantSummaryHttpResponse::from)
                        .toList(),
                value.page(),
                value.size(),
                value.totalElements());
    }
}
