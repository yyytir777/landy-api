package com.landy.admin.presentation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;

/**
 * 어드민이 계약서를 읽고 입력한 임차인 후보 값이다. draft 스키마와 동일한 검증을 적용한다.
 */
public record AdminContractOcrAnalysisCompletionRequest(
        @NotNull @Valid AdminContractDraftValuesRequest values) {

    public AdminContractOcrAnalysisCompletionRequest(ContractOcrDraftValues values) {
        this(AdminContractDraftValuesRequest.from(values));
    }

    public AdminContractOcrAnalysisCompletionCommand toCommand() {
        return new AdminContractOcrAnalysisCompletionCommand(values.toValues());
    }
}
