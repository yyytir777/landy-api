package com.landy.core.feedback.implementation;

import com.landy.core.feedback.domain.type.ContractRegistrationCancelReason;
import com.landy.usecases.feedback.application.type.ExternalContractRegistrationCancelReason;

/** 공개 사유 어휘를 저장하는 도메인 어휘로 변환한다. */
public final class ContractRegistrationCancelFeedbackContractMapper {

    private ContractRegistrationCancelFeedbackContractMapper() {}

    public static ContractRegistrationCancelReason toReason(ExternalContractRegistrationCancelReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case REGISTER_LATER -> ContractRegistrationCancelReason.REGISTER_LATER;
            case INFORMATION_NOT_READY -> ContractRegistrationCancelReason.INFORMATION_NOT_READY;
            case DIFFICULT_TO_USE -> ContractRegistrationCancelReason.DIFFICULT_TO_USE;
            case MISSING_FEATURES -> ContractRegistrationCancelReason.MISSING_FEATURES;
            case TECHNICAL_ISSUES -> ContractRegistrationCancelReason.TECHNICAL_ISSUES;
            case OTHER -> ContractRegistrationCancelReason.OTHER;
        };
    }
}
