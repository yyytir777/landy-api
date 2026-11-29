package com.landy.core.rental.payment.application;

import java.time.YearMonth;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.payment.implementation.PaymentManager;
import com.landy.core.rental.payment.implementation.PaymentReader;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentSettlementResponse;
import com.landy.usecases.rental.payment.application.dto.SettleOverduePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;

/**
 * HTTP 타입에 의존하지 않는 공용 입력으로 query/command use case에 위임하는 façade다.
 */
@Service
@RequiredArgsConstructor
public class PaymentService implements PaymentUseCase {

    private final PaymentReader paymentReader;
    private final PaymentManager paymentManager;

    @Override
    public PaymentListResponse getPayments(
            Long userId, Long tenantId, YearMonth from, YearMonth to, PageQuery pageQuery) {
        return paymentReader.getPayments(userId, tenantId, from, to, pageQuery);
    }

    @Override
    public PaymentResponse createPayment(Long userId, CreatePaymentCommand command) {
        return paymentManager.createPayment(userId, command);
    }

    @Override
    public CreatePaymentsResponse createPayments(Long userId, CreatePaymentsCommand command) {
        return paymentManager.createPayments(userId, command);
    }

    @Override
    public PaymentSettlementResponse settleOverduePayments(Long userId, SettleOverduePaymentsCommand command) {
        return paymentManager.settleOverduePayments(userId, command);
    }

    @Override
    public PaymentResponse updatePayment(Long userId, Long paymentId, UpdatePaymentCommand command) {
        return paymentManager.updatePayment(userId, paymentId, command);
    }

    @Override
    public void deletePayment(Long userId, Long paymentId) {
        paymentManager.deletePayment(userId, paymentId);
    }
}
