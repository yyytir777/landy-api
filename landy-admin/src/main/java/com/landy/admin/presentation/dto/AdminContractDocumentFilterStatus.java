package com.landy.admin.presentation.dto;

/** 새 문서 API의 처리 결과 어휘다. 저장된 DISCARDED는 HTTP에서 REJECTED로 표시한다. */
public enum AdminContractDocumentFilterStatus {
    REGISTERED,
    REJECTED
}
