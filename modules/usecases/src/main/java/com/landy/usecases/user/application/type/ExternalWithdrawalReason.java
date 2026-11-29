package com.landy.usecases.user.application.type;

/** 사용자가 선택한 탈퇴 사유의 공개 어휘다. 생략하면 미응답이다. */
public enum ExternalWithdrawalReason {
    NO_LONGER_NEEDED,
    MISSING_FEATURES,
    DIFFICULT_TO_USE,
    TECHNICAL_ISSUES,
    USING_ALTERNATIVE,
    OTHER
}
