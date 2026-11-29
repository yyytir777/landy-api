package com.landy.apis.rental.contract.presentation.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractWarning;

/** 저장된 초안을 바꾸지 않고 신구 HTTP 주기 필드를 함께 제공한다. */
public record ContractDraftHttpResponse(
        UUID documentId,
        int clientRevision,
        ContractDraftHttpValues values,
        List<ContractWarning> warnings,
        LocalDateTime updatedAt) {
    /** 초안 revision과 warning을 그대로 보존해 편집 충돌 계약을 유지한다. */
    public static ContractDraftHttpResponse from(ContractDraftResponse source) {
        if (source == null) {
            return null;
        }
        return new ContractDraftHttpResponse(
                source.documentId(),
                source.clientRevision(),
                ContractDraftHttpValues.from(source.values()),
                source.warnings(),
                source.updatedAt());
    }
}
