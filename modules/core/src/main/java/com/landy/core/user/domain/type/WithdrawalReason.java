package com.landy.core.user.domain.type;

/** 영구 보관하는 탈퇴 사유다. 기존 값의 의미는 재사용하지 않는다. */
public enum WithdrawalReason {
    NO_LONGER_NEEDED,
    MISSING_FEATURES,
    DIFFICULT_TO_USE,
    TECHNICAL_ISSUES,
    USING_ALTERNATIVE,
    OTHER
}
