package com.landy.apis.rental.payment.presentation.dto;

import java.time.LocalDate;
import java.time.YearMonth;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import com.landy.usecases.rental.application.dto.RentalInputConstraints;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

public record UpdatePaymentRequest(
        YearMonth billingMonth,
        LocalDate paidAt,
        @Positive @Max(RentalInputConstraints.MAX_AMOUNT) Long amount,
        /**
         * 기존 DTO에 추가된 명시 배분이다. 임대료·관리비 몫을 함께 보내면 수정 결과에 저장된다.
         * 배분 없이 총액이나 귀속월을 바꾸면 변경 후 청구 라인에 맞춰 관리비 우선으로 다시 배분해
         * 저장하고, 그 밖의 필드만 바꾸면 기존 배분을 유지한다.
         */
        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long rentAmount,

        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long maintenanceAmount,

        ExternalPaymentSource paymentSource) {

    public UpdatePaymentCommand toCommand() {
        return new UpdatePaymentCommand(billingMonth, paidAt, amount, rentAmount, maintenanceAmount, paymentSource);
    }
}
