package com.landy.apis.rental.tenant.presentation.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;

/**
 * @deprecated {@link RentalContractListResponse}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyTenantListResponse(List<LegacyTenantResponse> items) {

    /** 목록의 각 계약에 같은 HTTP 어휘를 적용한다. */
    public static LegacyTenantListResponse from(TenantListResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyTenantListResponse(
                source.items().stream().map(LegacyTenantResponse::from).toList());
    }
}
