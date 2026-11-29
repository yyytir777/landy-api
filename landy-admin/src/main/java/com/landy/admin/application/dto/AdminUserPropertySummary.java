package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.application.readmodel.AdminUserArchivePropertyRow;
import com.landy.admin.domain.entity.AdminProperty;

public record AdminUserPropertySummary(
        Long propertyId,
        String name,
        String address,
        Long activeTenantCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime deletedAt,
        Long retainedTenantCount) {

    public static AdminUserPropertySummary from(AdminProperty property, long activeTenantCount) {
        return new AdminUserPropertySummary(
                property.getPropertyId(),
                property.getName(),
                property.getAddress(),
                activeTenantCount,
                property.getCreatedAt(),
                property.getUpdatedAt(),
                property.getDeletedAt(),
                null);
    }

    public static AdminUserPropertySummary fromArchive(AdminUserArchivePropertyRow property) {
        return new AdminUserPropertySummary(
                property.propertyId(),
                property.name(),
                property.address(),
                0L,
                property.createdAt(),
                property.updatedAt(),
                property.deletedAt(),
                property.retainedTenantCount());
    }
}
