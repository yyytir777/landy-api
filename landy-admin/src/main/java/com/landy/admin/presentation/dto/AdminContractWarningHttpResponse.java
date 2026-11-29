package com.landy.admin.presentation.dto;

import com.landy.contractocr.application.dto.ContractOcrWarning;
import com.landy.contractocr.domain.type.ContractOcrDraftField;
import com.landy.contractocr.domain.type.ContractOcrWarningCode;

/** 저장 artifact의 필드 이름을 관리자 폼의 이름에 연결한다. */
public record AdminContractWarningHttpResponse(String field, ContractOcrWarningCode code, String message) {

    public static AdminContractWarningHttpResponse from(ContractOcrWarning warning) {
        String field = warning.field() == ContractOcrDraftField.rentBillingCycle
                ? "rentChargeFrequency"
                : warning.field().name();
        return new AdminContractWarningHttpResponse(field, warning.code(), warning.message());
    }
}
