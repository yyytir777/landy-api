package com.landy.apis.rental.contract.presentation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.usecases.rental.contract.application.dto.SaveContractDraftCommand;

/** 사용자가 수정한 검수값을 다음 revision으로 저장하는 신규 계약서 API 요청이다. */
public record SaveContractDraftRequest(
        @JsonProperty(required = true) @Min(0) int clientRevision,
        @NotNull @Valid ContractDraftHttpValues values) {

    public SaveContractDraftCommand toCommand() {
        return new SaveContractDraftCommand(clientRevision, values.toCanonical());
    }
}
