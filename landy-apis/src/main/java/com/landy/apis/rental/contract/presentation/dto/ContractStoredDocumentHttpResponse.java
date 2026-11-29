package com.landy.apis.rental.contract.presentation.dto;

import java.time.LocalDateTime;
import java.util.UUID;

import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentDetailResponse;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/** 보관 문서의 중첩 초안에도 신구 주기 HTTP 필드를 일관되게 제공한다. */
public record ContractStoredDocumentHttpResponse(
        UUID documentId,
        Long propertyId,
        ExternalContractStoredDocumentStatus status,
        ContractDraftHttpResponse draft,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
    /** 문서 상태와 시각을 유지하고 중첩 초안만 HTTP 계약으로 변환한다. */
    public static ContractStoredDocumentHttpResponse from(ContractStoredDocumentDetailResponse source) {
        if (source == null) {
            return null;
        }
        return new ContractStoredDocumentHttpResponse(
                source.documentId(),
                source.propertyId(),
                source.status(),
                ContractDraftHttpResponse.from(source.draft()),
                source.createdAt(),
                source.updatedAt());
    }
}
