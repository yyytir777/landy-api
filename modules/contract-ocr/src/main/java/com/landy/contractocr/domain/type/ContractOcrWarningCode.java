package com.landy.contractocr.domain.type;

/** 초안 warning의 사유 코드다. 초안 JSON과 관리자 응답의 {@code warnings[].code} 값이며 상수를 공개 계약(usecases)과 같게 둔다. */
public enum ContractOcrWarningCode {
    MISSING_VALUE,
    AMBIGUOUS_VALUE,
    INVALID_FORMAT,
    INCONSISTENT_VALUE
}
