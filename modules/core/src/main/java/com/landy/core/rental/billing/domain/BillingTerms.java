package com.landy.core.rental.billing.domain;

import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

public record BillingTerms(
        long rentPrice,
        long maintenanceFee,
        int paymentDay,
        BillingTiming billingTiming,
        BillingCycle rentBillingCycle) {

    /**
     * 계약·정책 쓰기는 납부 생성이 가능한 회차 합계까지만 허용한다. 연세도 임대료와 월 관리비가 함께 청구되는
     * 회차가 있으므로 같은 상한을 쓴다. 과거 조건 조회는 이 검증을 호출하지 않는다.
     */
    public static void validateAmounts(Long rentPrice, Long maintenanceFee) {
        if (rentPrice == null) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_AMOUNT_INVALID);
        }
        try {
            long rent = new Money(rentPrice).won();
            long maintenance = new Money(maintenanceFee == null ? 0L : maintenanceFee).won();
            // 각 항목을 먼저 제한했으므로 덧셈 자체는 long 범위를 넘지 않는다.
            new Money(rent + maintenance);
        } catch (IllegalArgumentException exception) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_AMOUNT_INVALID);
        }
    }
}
