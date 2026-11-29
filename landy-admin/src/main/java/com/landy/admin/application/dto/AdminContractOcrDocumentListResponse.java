package com.landy.admin.application.dto;

import java.util.List;

public record AdminContractOcrDocumentListResponse(
        List<AdminContractOcrDocumentSummary> documents, int page, int size, long totalElements) {

    public static AdminContractOcrDocumentListResponse of(
            List<AdminContractOcrDocumentSummary> documents, int page, int size, long totalElements) {
        return new AdminContractOcrDocumentListResponse(documents, page, size, totalElements);
    }
}
