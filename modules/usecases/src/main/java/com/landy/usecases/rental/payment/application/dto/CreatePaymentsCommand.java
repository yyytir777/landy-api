package com.landy.usecases.rental.payment.application.dto;

import java.util.List;

/** 일괄 납부 등록 입력이다. 잘못된 null 목록과 항목은 application의 기존 검증에서 거절한다. */
public record CreatePaymentsCommand(List<CreatePaymentCommand> payments) {

    public static final int MAX_PAYMENT_COUNT = 100;
}
