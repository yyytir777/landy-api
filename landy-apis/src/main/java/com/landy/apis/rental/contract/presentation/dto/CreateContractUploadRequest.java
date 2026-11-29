package com.landy.apis.rental.contract.presentation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;

/** 계약서 제출 묶음과 문서별 파일 메타데이터를 받는다. */
public record CreateContractUploadRequest(
        @NotNull @Positive Long propertyId,
        @NotNull @Size(min = 1, max = 10) List<@NotNull @Valid CreateContractUploadDocumentRequest> documents) {

    public CreateContractJobCommand toCommand() {
        return new CreateContractJobCommand(
                propertyId,
                documents.stream()
                        .map(CreateContractUploadDocumentRequest::toCommand)
                        .toList());
    }
}
