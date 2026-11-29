package com.landy.apis.rental.contract.presentation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;

public record SubmitContractUploadRequest(
        @NotNull @Size(min = 1, max = 60) List<@NotNull @Valid SubmitContractUploadFileRequest> files) {

    public CommitContractJobCommand toCommand() {
        return new CommitContractJobCommand(
                files.stream().map(SubmitContractUploadFileRequest::toCommand).toList());
    }
}
