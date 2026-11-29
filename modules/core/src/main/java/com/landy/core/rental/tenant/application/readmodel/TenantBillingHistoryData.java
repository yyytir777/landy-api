package com.landy.core.rental.tenant.application.readmodel;

import java.time.YearMonth;
import java.util.Map;

import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;

/**
 * 같은 일괄 조회에서 얻은 내부 조립용 값이다. DB에 저장하거나 HTTP 응답으로 직접 반환하지 않는다.
 *
 * <p>account는 계약·정책 이력·납부액으로 이루어진 기존 계산 엔진 입력이고, payments는 납부일·출처·수정 시각까지
 * 포함하는 실제 원장 표현이다. 같은 납부 조회 결과로 월별 청구와 선택적인 payment를 조립하므로,
 * 응답을 만들기 위해 납부를 다시 조회하지 않는다. 청구 반영액을 제한해도 실제 초과 납부액은 여기에 보존된다.
 */
public record TenantBillingHistoryData(PaymentAccountSnapshot account, Map<YearMonth, PaymentResponse> payments) {

    public TenantBillingHistoryData {
        payments = Map.copyOf(payments);
    }
}
