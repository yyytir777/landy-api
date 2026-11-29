package com.landy.admin.contractocr.presentation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.contractocr.application.dto.ContractOcrFailureCommand;
import com.landy.contractocr.domain.type.ContractOcrFailureType;

/**
 * Lambda worker가 분석 실패를 알릴 때 호출하는 failure callback 요청 본문이다.
 */
public record ContractOcrFailureRequest(
        @JsonProperty(required = true) @Min(1) @Max(1) int schemaVersion,
        @NotBlank @Size(max = 128) String invocationId,
        @NotNull ContractOcrFailureType errorType,
        @JsonProperty(required = true) boolean retryable) {

    public ContractOcrFailureCommand toCommand() {
        return new ContractOcrFailureCommand(schemaVersion, invocationId, errorType, retryable);
    }
}
