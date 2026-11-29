package com.landy.apis.rental.tenant.presentation.dto;

import java.util.List;

import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;

public record RentalContractListResponse(List<RentalContractResponse> items) {

    /** 목록의 각 계약에 같은 HTTP 어휘를 적용한다. */
    public static RentalContractListResponse from(TenantListResponse source) {
        if (source == null) {
            return null;
        }
        return new RentalContractListResponse(
                source.items().stream().map(RentalContractResponse::from).toList());
    }
}
