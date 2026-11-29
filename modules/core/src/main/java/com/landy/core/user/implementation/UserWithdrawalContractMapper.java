package com.landy.core.user.implementation;

import com.landy.core.user.domain.type.WithdrawalReason;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;
import com.landy.usecases.user.application.type.ExternalWithdrawalReason;

/** 공개 사유 어휘를 도메인 값으로 변환하고, 외부 철회 전에 직접 입력 검증을 끝낸다. */
public final class UserWithdrawalContractMapper {

    private UserWithdrawalContractMapper() {}

    public static UserWithdrawalFeedback toFeedback(UserWithdrawalCommand command) {
        WithdrawalReason reason = toReason(command.reason());
        return UserWithdrawalFeedback.of(reason, command.reasonDetail());
    }

    private static WithdrawalReason toReason(ExternalWithdrawalReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case NO_LONGER_NEEDED -> WithdrawalReason.NO_LONGER_NEEDED;
            case MISSING_FEATURES -> WithdrawalReason.MISSING_FEATURES;
            case DIFFICULT_TO_USE -> WithdrawalReason.DIFFICULT_TO_USE;
            case TECHNICAL_ISSUES -> WithdrawalReason.TECHNICAL_ISSUES;
            case USING_ALTERNATIVE -> WithdrawalReason.USING_ALTERNATIVE;
            case OTHER -> WithdrawalReason.OTHER;
        };
    }
}
