package com.landy.admin.application.dto;

import java.util.List;

public record AdminContractDocumentFilesResponse(List<AdminContractDocumentFile> files) {

    public static AdminContractDocumentFilesResponse from(AdminContractOcrSourceViewResponse result) {
        return new AdminContractDocumentFilesResponse(result.sources().stream()
                .map(source -> new AdminContractDocumentFile(
                        source.sourceId(),
                        source.sourceIndex(),
                        source.contentType(),
                        source.url(),
                        source.expiresAt()))
                .toList());
    }
}
