package com.landy.usecases.rental.tenant.application.dto;

public record CreateTenantResponse(Long tenantId) {

    public static CreateTenantResponse of(Long tenantId) {
        return new CreateTenantResponse(tenantId);
    }
}
