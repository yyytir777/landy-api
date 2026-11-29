package com.landy.admin.contractocr.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.landy.contractocr.application.dto.ContractOcrArtifactCommand;

/**
 * 내부 callback request에서 S3 artifact reference를 받기 위한 요청 DTO다.
 */
public record ContractOcrArtifactRequest(
        @NotBlank @Size(max = 1024) String key,
        @NotBlank @Size(max = 1024) String versionId,
        @NotBlank @Pattern(regexp = "^[A-Za-z0-9+/]{43}=$") String checksumSha256) {

    public ContractOcrArtifactCommand toCommand() {
        return new ContractOcrArtifactCommand(key, versionId, checksumSha256);
    }
}
