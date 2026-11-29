package com.landy.apis.rental.payment.presentation;

import java.time.YearMonth;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.payment.presentation.dto.CreatePaymentRequest;
import com.landy.apis.rental.payment.presentation.dto.CreatePaymentsRequest;
import com.landy.apis.rental.payment.presentation.dto.SettleOverduePaymentsRequest;
import com.landy.apis.rental.payment.presentation.dto.UpdatePaymentRequest;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentSettlementResponse;
import com.landy.web.auth.presentation.Auth;
import com.landy.web.global.presentation.paging.Pagination;
import com.landy.web.global.presentation.paging.PaginationRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/payments")
public class PaymentController {

    private final PaymentUseCase paymentUseCase;

    @GetMapping
    public ResponseEntity<PaymentListResponse> getPayments(
            @Auth Long userId,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) YearMonth from,
            @RequestParam(required = false) YearMonth to,
            @Parameter(hidden = true) @Pagination PaginationRequest pagination) {
        PaymentListResponse response = paymentUseCase.getPayments(userId, tenantId, from, to, pagination.toQuery());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @PostMapping
    @ApiResponse(
            responseCode = "201",
            description = "납부 내역 등록",
            content =
                    @Content(mediaType = "application/json", schema = @Schema(implementation = PaymentResponse.class)))
    public ResponseEntity<PaymentResponse> createPayment(
            @Auth Long userId, @Valid @RequestBody CreatePaymentRequest request) {
        PaymentResponse response = paymentUseCase.createPayment(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/batch")
    public ResponseEntity<CreatePaymentsResponse> createPayments(
            @Auth Long userId, @Valid @RequestBody CreatePaymentsRequest request) {
        CreatePaymentsResponse response = paymentUseCase.createPayments(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/settlements")
    public ResponseEntity<PaymentSettlementResponse> settleOverduePayments(
            @Auth Long userId, @Valid @RequestBody SettleOverduePaymentsRequest request) {
        PaymentSettlementResponse response = paymentUseCase.settleOverduePayments(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @PatchMapping("/{paymentId}")
    public ResponseEntity<PaymentResponse> updatePayment(
            @Auth Long userId, @PathVariable Long paymentId, @Valid @RequestBody UpdatePaymentRequest request) {
        PaymentResponse response = paymentUseCase.updatePayment(userId, paymentId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @DeleteMapping("/{paymentId}")
    public ResponseEntity<Void> deletePayment(@Auth Long userId, @PathVariable Long paymentId) {
        paymentUseCase.deletePayment(userId, paymentId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}
