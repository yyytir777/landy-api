package com.landy.usecases.feedback.application.dto;

import com.landy.usecases.feedback.application.type.ExternalContractRegistrationCancelReason;

/** 등록 취소 의견이다. 사용자의 계정은 본문이 아니라 인증 경계에서 전달한다. */
public record ContractRegistrationCancelFeedbackCommand(
        ExternalContractRegistrationCancelReason reason, String reasonDetail) {}
