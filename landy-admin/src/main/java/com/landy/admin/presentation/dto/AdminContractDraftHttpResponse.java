package com.landy.admin.presentation.dto;

import com.landy.admin.application.dto.AdminContractDocumentDraftResponse;
import com.landy.admin.application.dto.AdminContractOcrDraftResponse;

/** 보관값을 저장 DTO와 분리해 관리자 HTTP의 정규 필드로 제공한다. */
public record AdminContractDraftHttpResponse(String documentId, AdminContractDraftValuesResponse values) {

    public static AdminContractDraftHttpResponse from(AdminContractDocumentDraftResponse value) {
        return new AdminContractDraftHttpResponse(
                value.documentId(), AdminContractDraftValuesResponse.from(value.values()));
    }

    public static AdminContractDraftHttpResponse from(AdminContractOcrDraftResponse value) {
        return new AdminContractDraftHttpResponse(
                value.documentId(), AdminContractDraftValuesResponse.from(value.values()));
    }
}
