package com.landy.admin.application.dto;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;

public record AdminRegisterContractDocumentCommand(
        ContractOcrDraftValues values, AdminContractPropertySelection propertySelection, boolean allowContractOverlap) {

    public AdminRegisterContractDocumentCommand(ContractOcrDraftValues values) {
        this(values, null, false);
    }

    public AdminRegisterContractDocumentCommand(
            ContractOcrDraftValues values, AdminContractPropertySelection propertySelection) {
        this(values, propertySelection, false);
    }

    public AdminRegisterContractDocumentCommand(ContractOcrDraftValues values, boolean allowContractOverlap) {
        this(values, null, allowContractOverlap);
    }
}
