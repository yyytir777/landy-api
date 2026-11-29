package com.landy.core.rental.alimtalk.application.message;

import java.time.LocalDate;
import java.time.YearMonth;

/** 미납 고지서에 포함되는 한 회차의 확정 금액이다. 부분 납부를 차감한 잔액을 별도로 보관한다. */
public record AlimtalkInvoiceInstallment(
        YearMonth billingMonth, LocalDate dueDate, long chargeAmount, long paidAmount, long remainingAmount) {

    public static AlimtalkInvoiceInstallment of(
            YearMonth billingMonth, LocalDate dueDate, long chargeAmount, long paidAmount, long remainingAmount) {
        return new AlimtalkInvoiceInstallment(billingMonth, dueDate, chargeAmount, paidAmount, remainingAmount);
    }
}
