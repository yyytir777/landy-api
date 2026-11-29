package com.landy.apis.user.presentation.dto;

import jakarta.validation.constraints.Size;

import com.landy.usecases.user.application.dto.UserWithdrawalCommand;
import com.landy.usecases.user.application.type.ExternalWithdrawalReason;

/** 사유와 직접 입력은 각각 선택이다. 직접 입력의 길이는 정규화 전 원문을 기준으로 한다. */
public record UserWithdrawalRequest(
        ExternalWithdrawalReason reason, @Size(max = 500) String reasonDetail) {

    public UserWithdrawalCommand toCommand() {
        return new UserWithdrawalCommand(reason, reasonDetail);
    }
}
