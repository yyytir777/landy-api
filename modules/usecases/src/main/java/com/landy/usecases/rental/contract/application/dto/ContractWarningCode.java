package com.landy.usecases.rental.contract.application.dto;

/**
 * draft warning의 사유를 앱이 분기할 수 있도록 고정 코드로 표현한다.
 */
public enum ContractWarningCode {
    MISSING_VALUE,
    AMBIGUOUS_VALUE,
    INVALID_FORMAT,
    INCONSISTENT_VALUE
}
