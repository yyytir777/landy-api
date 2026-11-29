package com.landy.apis.rental.contract.presentation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;

public record CreateContractUploadFileRequest(
        @NotNull @Min(0) @Max(5) Integer fileIndex,
        @NotBlank @Pattern(regexp = "image/(jpeg|png)") String contentType,
        @NotNull @Min(1) @Max(20L * 1024 * 1024) Long contentLength,
        @NotBlank @Pattern(regexp = "^[A-Za-z0-9+/]{43}=$") String checksumSha256) {

    public CreateContractSourceCommand toCommand() {
        return new CreateContractSourceCommand(fileIndex, contentType, contentLength, checksumSha256);
    }
}
