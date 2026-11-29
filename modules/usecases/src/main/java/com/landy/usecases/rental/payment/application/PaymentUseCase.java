package com.landy.usecases.rental.payment.application;

import java.time.YearMonth;

import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentSettlementResponse;
import com.landy.usecases.rental.payment.application.dto.SettleOverduePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;

/** 본인 임차인의 납부 내역 조회·등록·수정·삭제와 미납 정산을 제공하는 공개 계약이다. */
public interface PaymentUseCase {

    /** 임차인·귀속월 조건에 맞는 본인 납부 내역 조회를 위임한다. 공용 페이징 입력을 사용해 HTTP와 저장 기술을 분리한다. */
    PaymentListResponse getPayments(Long userId, Long tenantId, YearMonth from, YearMonth to, PageQuery pageQuery);

    /** 단일 납부의 권한·청구·중복 검증과 저장을 하나의 구현 작업에 위임하는 유스케이스 진입점이다. */
    PaymentResponse createPayment(Long userId, CreatePaymentCommand command);

    /** 여러 납부를 원자적으로 등록하도록 일괄 작업에 위임한다. command를 그대로 전달해 개별 항목 검증과 오류 위치 판단을 구현 계층에 모은다. */
    CreatePaymentsResponse createPayments(Long userId, CreatePaymentsCommand command);

    /** 선택한 임차인의 미납 회차를 지정 납부일 기준으로 정산하도록 위임한다. 신규 기록과 기존 부분 납부 보정은 구현 계층에서 구분한다. */
    PaymentSettlementResponse settleOverduePayments(Long userId, SettleOverduePaymentsCommand command);

    /** 소유자 확인과 PATCH 입력 처리가 필요한 납부 수정을 구현 계층에 위임한다. */
    PaymentResponse updatePayment(Long userId, Long paymentId, UpdatePaymentCommand command);

    /** 본인의 납부 기록을 이력 보존 정책에 따라 삭제하도록 위임한다. */
    void deletePayment(Long userId, Long paymentId);
}
