package com.landy.admin.application.dto;

import com.landy.admin.domain.entity.AdminProperty;

public record AdminUpdatePropertyResponse(Long propertyId, Long userId, String name, String address) {

    public static AdminUpdatePropertyResponse from(AdminProperty property) {
        return new AdminUpdatePropertyResponse(
                property.getPropertyId(), property.getUserId(), property.getName(), property.getAddress());
    }
}
