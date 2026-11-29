package com.landy.admin.application.dto;

import java.util.List;
import java.util.Map;

import com.landy.admin.application.readmodel.AdminUserArchivePropertyRow;
import com.landy.admin.domain.entity.AdminProperty;

public record AdminUserPropertyListResponse(List<AdminUserPropertySummary> properties) {

    public static AdminUserPropertyListResponse from(List<AdminProperty> results, Map<Long, Long> tenantCounts) {
        return new AdminUserPropertyListResponse(results.stream()
                .map(property -> AdminUserPropertySummary.from(
                        property, tenantCounts.getOrDefault(property.getPropertyId(), 0L)))
                .toList());
    }

    public static AdminUserPropertyListResponse fromArchive(List<AdminUserArchivePropertyRow> properties) {
        return new AdminUserPropertyListResponse(
                properties.stream().map(AdminUserPropertySummary::fromArchive).toList());
    }
}
