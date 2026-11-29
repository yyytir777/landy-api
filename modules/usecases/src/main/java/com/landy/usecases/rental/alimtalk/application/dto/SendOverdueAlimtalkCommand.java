package com.landy.usecases.rental.alimtalk.application.dto;

import java.time.YearMonth;

/** 전체 미납 안내의 가장 오래된 귀속월과 확인한 내용의 식별값이다. token 생략은 기존 클라이언트 호환용이다. */
public record SendOverdueAlimtalkCommand(YearMonth billingMonth, String confirmationToken) {

    public SendOverdueAlimtalkCommand(YearMonth billingMonth) {
        this(billingMonth, null);
    }
}
