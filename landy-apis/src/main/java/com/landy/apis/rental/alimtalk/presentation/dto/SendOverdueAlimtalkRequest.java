package com.landy.apis.rental.alimtalk.presentation.dto;

import java.time.YearMonth;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;

/** 미리보기의 기준 귀속월과 확인 식별값을 되돌려 보낸다. 본문·금액은 서버에서 재계산하며 변경되면 거절한다. */
public record SendOverdueAlimtalkRequest(
        @NotNull YearMonth billingMonth,
        @Pattern(regexp = "[0-9a-f]{64}") String confirmationToken) {

    public SendOverdueAlimtalkRequest(YearMonth billingMonth) {
        this(billingMonth, null);
    }

    public SendOverdueAlimtalkCommand toCommand() {
        return new SendOverdueAlimtalkCommand(billingMonth, confirmationToken);
    }
}
