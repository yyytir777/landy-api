package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminProperty;

public record AdminPropertySummary(
        Long propertyId,
        Long userId,
        String userEmail,
        String name,
        String address,
        Long activeTenantCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime deletedAt) {

    public static AdminPropertySummary from(AdminProperty property, String userEmail, long activeTenantCount) {
        return new AdminPropertySummary(
                property.getPropertyId(),
                property.getUserId(),
                userEmail,
                property.getName(),
                property.getAddress(),
                activeTenantCount,
                property.getCreatedAt(),
                property.getUpdatedAt(),
                property.getDeletedAt());
    }
}
