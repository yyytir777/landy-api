package com.landy.apis.rental.payment.presentation.dto;

import java.time.LocalDate;
import java.time.YearMonth;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import com.landy.usecases.rental.application.dto.RentalInputConstraints;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

public record CreatePaymentRequest(
        @NotNull Long tenantId,
        @NotNull YearMonth billingMonth,
        @NotNull LocalDate paidAt,

        @NotNull @Positive @Max(RentalInputConstraints.MAX_AMOUNT) Long amount,
        /**
         * 기존 DTO에 추가된 명시 배분이다. 임대료·관리비 몫을 함께 보내면 그 값이 저장되고,
         * 생략하면 서버가 해당 귀속월의 청구 라인을 확인해 관리비 우선으로 배분한 값을 저장한다.
         * 한쪽만 보내거나 합계가 amount와 다르면 422다.
         */
        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long rentAmount,

        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long maintenanceAmount,

        @NotNull ExternalPaymentSource paymentSource) {

    public CreatePaymentCommand toCommand() {
        return new CreatePaymentCommand(
                tenantId, billingMonth, paidAt, amount, rentAmount, maintenanceAmount, paymentSource);
    }
}
