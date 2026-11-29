package com.landy.contractocr.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.landy.contractocr.domain.type.ContractOcrAnalysisState;

/**
 * OCR가 제안한 값이며 계약서 확정값이나 등록 결과가 아니다. 관리자 HTTP 응답 본문이므로 구성 요소 순서와 {@code values}·
 * {@code warnings[]} 형태를 바꾸지 않는다.
 */
public record ContractOcrAnalysisResponse(
        UUID analysisId,
        UUID documentId,
        ContractOcrAnalysisState status,
        Instant deadlineAt,
        ContractOcrDraftValues values,
        List<ContractOcrWarning> warnings,
        String failureType,
        Instant requestedAt) {

    public ContractOcrAnalysisResponse {
        warnings = List.copyOf(warnings);
    }

    public static ContractOcrAnalysisResponse of(
            UUID analysisId,
            UUID documentId,
            ContractOcrAnalysisState status,
            Instant deadlineAt,
            ContractOcrDraftValues values,
            List<ContractOcrWarning> warnings,
            String failureType,
            Instant requestedAt) {
        return new ContractOcrAnalysisResponse(
                analysisId, documentId, status, deadlineAt, values, warnings, failureType, requestedAt);
    }
}
