package com.landy.usecases.rental.contract.application.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 앱의 draft 조회/수정 응답으로 임차인 후보 값과 warning, revision을 전달한다.
 */
public record ContractDraftResponse(
        UUID documentId,
        int clientRevision,
        ContractDraftValues values,
        List<ContractWarning> warnings,
        LocalDateTime updatedAt) {

    public ContractDraftResponse {
        warnings = List.copyOf(warnings);
    }

    public static ContractDraftResponse of(
            UUID documentId,
            int clientRevision,
            ContractDraftValues values,
            List<ContractWarning> warnings,
            LocalDateTime updatedAt) {
        return new ContractDraftResponse(documentId, clientRevision, values, warnings, updatedAt);
    }
}
