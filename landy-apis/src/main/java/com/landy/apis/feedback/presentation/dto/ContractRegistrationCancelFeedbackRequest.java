package com.landy.apis.feedback.presentation.dto;

import jakarta.validation.constraints.Size;

import com.landy.usecases.feedback.application.dto.ContractRegistrationCancelFeedbackCommand;
import com.landy.usecases.feedback.application.type.ExternalContractRegistrationCancelReason;

/** 등록 취소 응답이다. 계정 ID와 아직 생성하지 않은 계약 ID는 본문에 받지 않는다. */
public record ContractRegistrationCancelFeedbackRequest(
        ExternalContractRegistrationCancelReason reason,
        @Size(max = 500) String reasonDetail) {

    public ContractRegistrationCancelFeedbackCommand toCommand() {
        return new ContractRegistrationCancelFeedbackCommand(reason, reasonDetail);
    }
}
