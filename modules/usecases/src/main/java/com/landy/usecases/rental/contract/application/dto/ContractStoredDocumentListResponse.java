package com.landy.usecases.rental.contract.application.dto;

import java.util.List;

/**
 * 보관된 계약서 목록 조회 결과와 페이지 정보를 담는다.
 */
public record ContractStoredDocumentListResponse(
        List<ContractStoredDocumentSummary> items, int page, int size, boolean hasNext) {

    public ContractStoredDocumentListResponse {
        items = List.copyOf(items);
    }

    public static ContractStoredDocumentListResponse of(
            List<ContractStoredDocumentSummary> items, int page, int size, boolean hasNext) {
        return new ContractStoredDocumentListResponse(items, page, size, hasNext);
    }
}
