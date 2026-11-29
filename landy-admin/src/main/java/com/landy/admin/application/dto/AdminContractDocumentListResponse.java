package com.landy.admin.application.dto;

import java.util.List;

public record AdminContractDocumentListResponse(
        List<AdminContractDocumentResponse> documents, int page, int size, long totalElements) {

    public static AdminContractDocumentListResponse from(AdminContractOcrDocumentListResponse result) {
        return new AdminContractDocumentListResponse(
                result.documents().stream()
                        .map(AdminContractDocumentResponse::from)
                        .toList(),
                result.page(),
                result.size(),
                result.totalElements());
    }
}
