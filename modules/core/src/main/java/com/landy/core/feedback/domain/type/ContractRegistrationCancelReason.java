package com.landy.core.feedback.domain.type;

/** 계약 등록을 저장 전에 취소한 이유다. */
public enum ContractRegistrationCancelReason {
    REGISTER_LATER,
    INFORMATION_NOT_READY,
    DIFFICULT_TO_USE,
    MISSING_FEATURES,
    TECHNICAL_ISSUES,
    OTHER
}
