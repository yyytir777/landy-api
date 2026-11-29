package com.landy.admin.contractocr.presentation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.contractocr.application.dto.ContractOcrClaimCommand;

/**
 * 이전 worker claim API가 invocation 식별자를 전달하던 호환 요청 DTO다.
 */
public record ContractOcrClaimRequest(
        @JsonProperty(required = true) @Min(1) @Max(1) int schemaVersion,
        @NotBlank @Size(max = 128) String invocationId) {

    public ContractOcrClaimCommand toCommand() {
        return new ContractOcrClaimCommand(invocationId);
    }
}
