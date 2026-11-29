package com.landy.apis.rental.contract.presentation.dto;

import java.util.List;

public record ContractUploadListResponse(List<ContractUploadSummary> items, int page, int size, boolean hasNext) {

    public ContractUploadListResponse {
        items = List.copyOf(items);
    }

    public static ContractUploadListResponse of(
            List<ContractUploadSummary> items, int page, int size, boolean hasNext) {
        return new ContractUploadListResponse(items, page, size, hasNext);
    }
}
