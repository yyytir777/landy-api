package com.landy.apis.rental.contract.presentation.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ContractUploadDocumentResponse(
        String documentId, int documentIndex, String status, Long tenantId, List<ContractUploadFileResponse> files) {

    public ContractUploadDocumentResponse {
        files = List.copyOf(files);
    }

    public static ContractUploadDocumentResponse of(
            String documentId,
            int documentIndex,
            String status,
            Long tenantId,
            List<ContractUploadFileResponse> files) {
        return new ContractUploadDocumentResponse(documentId, documentIndex, status, tenantId, files);
    }
}
