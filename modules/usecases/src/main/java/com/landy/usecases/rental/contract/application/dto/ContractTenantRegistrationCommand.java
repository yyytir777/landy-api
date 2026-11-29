package com.landy.usecases.rental.contract.application.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 검토된 draft 값을 실제 Tenant로 등록할 때 application 계층에 전달하는 command다.
 */
public record ContractTenantRegistrationCommand(
        @NotNull @Valid ContractDraftValues values,
        boolean notifyEnabled,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) Boolean allowContractOverlap) {

    public ContractTenantRegistrationCommand {
        allowContractOverlap = Boolean.TRUE.equals(allowContractOverlap);
    }

    public ContractTenantRegistrationCommand(ContractDraftValues values, boolean notifyEnabled) {
        this(values, notifyEnabled, false);
    }
}
