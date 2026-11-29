package com.landy.core.user.domain.vo;

import com.landy.core.global.domain.vo.FeedbackDetail;
import com.landy.core.user.domain.type.WithdrawalReason;

/** 외부 토큰 철회 전에 검증을 끝낸 탈퇴 의견이다. */
public record UserWithdrawalFeedback(WithdrawalReason reason, FeedbackDetail reasonDetail) {

    public static UserWithdrawalFeedback of(WithdrawalReason reason, String reasonDetail) {
        FeedbackDetail validatedDetail = FeedbackDetail.of(reasonDetail);
        return new UserWithdrawalFeedback(reason, validatedDetail);
    }
}
