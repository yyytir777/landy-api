package com.landy.apis.rental.contract.presentation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;

public record CreateContractUploadDocumentRequest(
        @NotNull @Size(min = 1, max = 6) List<@NotNull @Valid CreateContractUploadFileRequest> files) {

    public CreateContractDocumentCommand toCommand() {
        return new CreateContractDocumentCommand(
                files.stream().map(CreateContractUploadFileRequest::toCommand).toList());
    }
}
