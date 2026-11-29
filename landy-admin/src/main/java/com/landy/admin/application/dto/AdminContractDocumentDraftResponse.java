package com.landy.admin.application.dto;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;

/** 관리자 검수 입력에 다시 사용할 활성 보관 draft 값이다. 선택 OCR 결과와 별도로 제공한다. */
public record AdminContractDocumentDraftResponse(String documentId, ContractOcrDraftValues values) {

    public static AdminContractDocumentDraftResponse of(String documentId, ContractOcrDraftValues values) {
        return new AdminContractDocumentDraftResponse(documentId, values);
    }
}
