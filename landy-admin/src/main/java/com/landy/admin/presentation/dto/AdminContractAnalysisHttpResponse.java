package com.landy.admin.presentation.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.landy.contractocr.application.dto.ContractOcrAnalysisResponse;
import com.landy.contractocr.domain.type.ContractOcrAnalysisState;

/** OCR 제안값과 경고를 관리자 HTTP의 정규 필드에 맞춰 제공한다. */
public record AdminContractAnalysisHttpResponse(
        UUID analysisId,
        UUID documentId,
        ContractOcrAnalysisState status,
        Instant deadlineAt,
        AdminContractDraftValuesResponse values,
        List<AdminContractWarningHttpResponse> warnings,
        String failureType,
        Instant requestedAt) {

    public static AdminContractAnalysisHttpResponse from(ContractOcrAnalysisResponse value) {
        return new AdminContractAnalysisHttpResponse(
                value.analysisId(),
                value.documentId(),
                value.status(),
                value.deadlineAt(),
                AdminContractDraftValuesResponse.from(value.values()),
                value.warnings().stream()
                        .map(AdminContractWarningHttpResponse::from)
                        .toList(),
                value.failureType(),
                value.requestedAt());
    }
}
