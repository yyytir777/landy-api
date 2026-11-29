package com.landy.admin.application.dto;

import java.util.List;

import org.springframework.data.domain.Page;

public record AdminTenantListResponse(List<AdminTenantSummary> tenants, int page, int size, long totalElements) {

    public static AdminTenantListResponse from(Page<AdminTenantSummary> result) {
        return new AdminTenantListResponse(
                List.copyOf(result.getContent()), result.getNumber(), result.getSize(), result.getTotalElements());
    }
}
