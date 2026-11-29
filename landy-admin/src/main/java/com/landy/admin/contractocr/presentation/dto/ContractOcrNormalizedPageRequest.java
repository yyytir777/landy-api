package com.landy.admin.contractocr.presentation.dto;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.contractocr.application.dto.ContractOcrNormalizedPageCommand;

/**
 * OCR callback에서 정규화된 페이지 artifact 한 개를 전달한다.
 */
public record ContractOcrNormalizedPageRequest(
        @NotNull UUID sourceId,
        @JsonProperty(required = true) @Min(0) @Max(5) int pageIndex,
        @NotNull @Valid ContractOcrArtifactRequest artifact) {

    public ContractOcrNormalizedPageCommand toCommand() {
        return new ContractOcrNormalizedPageCommand(sourceId.toString(), pageIndex, artifact.toCommand());
    }
}
