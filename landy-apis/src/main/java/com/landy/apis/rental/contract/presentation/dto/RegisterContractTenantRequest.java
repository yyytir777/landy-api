package com.landy.apis.rental.contract.presentation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;

/** 검토한 계약서 입력을 임차인으로 확정하는 신규 계약서 API 요청이다. */
public record RegisterContractTenantRequest(
        @NotNull @Valid ContractDraftHttpValues values,
        @NotNull Boolean notifyEnabled,
        @Schema(defaultValue = "false") Boolean allowContractOverlap) {

    public ContractTenantRegistrationCommand toCommand() {
        return new ContractTenantRegistrationCommand(
                values.toCanonical(), notifyEnabled, Boolean.TRUE.equals(allowContractOverlap));
    }
}
