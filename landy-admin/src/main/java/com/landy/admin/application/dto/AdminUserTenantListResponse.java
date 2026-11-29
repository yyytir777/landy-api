package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminUserTenantListResponse(
        List<AdminUserTenantSummary> tenants, int page, int size, long totalElements) {

    public static AdminUserTenantListResponse from(Page<AdminUserTenantSummary> result) {
        return new AdminUserTenantListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
