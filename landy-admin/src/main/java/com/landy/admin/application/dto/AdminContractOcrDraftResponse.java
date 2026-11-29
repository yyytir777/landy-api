package com.landy.admin.application.dto;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;

/**
 * 폴백 문서 재등록 화면의 프리필용으로, 어드민이 직전에 제출했던 draft 값을 반환한다.
 */
public record AdminContractOcrDraftResponse(String documentId, ContractOcrDraftValues values) {}
