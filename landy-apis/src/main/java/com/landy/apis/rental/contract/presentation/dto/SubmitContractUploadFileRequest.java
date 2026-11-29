package com.landy.apis.rental.contract.presentation.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.contract.application.dto.CommitContractSourceCommand;

public record SubmitContractUploadFileRequest(
        @NotNull UUID fileId, @NotBlank @Size(max = 1024) String versionId) {

    public CommitContractSourceCommand toCommand() {
        return new CommitContractSourceCommand(fileId.toString(), versionId);
    }
}
