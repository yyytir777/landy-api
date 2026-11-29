package com.landy.admin.contractocr.presentation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;

/**
 * Lambda worker가 OCR과 LLM 완료 후 호출하는 analysis-completion callback 요청 본문이다.
 */
public record ContractOcrAnalysisCompletionRequest(
        @JsonProperty(required = true) @Min(1) @Max(1) int schemaVersion,
        @NotBlank @Size(max = 128) String invocationId,
        @NotNull @Valid ContractOcrArtifactRequest transcript,
        @NotNull @Size(min = 1, max = 6) List<@Valid ContractOcrNormalizedPageRequest> normalizedPages,
        @NotNull @Valid ContractOcrArtifactRequest draft,
        @NotBlank @Size(max = 256) String inputFingerprint,
        @NotBlank @Size(max = 100) String model,
        @NotBlank @Size(max = 100) String promptVersion,
        @NotBlank @Size(max = 100) String draftSchemaVersion) {

    public ContractOcrAnalysisCompletionCommand toCommand() {
        return new ContractOcrAnalysisCompletionCommand(
                schemaVersion,
                invocationId,
                transcript.toCommand(),
                normalizedPages.stream()
                        .map(ContractOcrNormalizedPageRequest::toCommand)
                        .toList(),
                draft.toCommand(),
                inputFingerprint,
                model,
                promptVersion,
                draftSchemaVersion);
    }
}
