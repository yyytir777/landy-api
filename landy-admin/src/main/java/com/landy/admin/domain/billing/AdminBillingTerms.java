package com.landy.admin.domain.billing;

import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.domain.vo.AdminMoney;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 한 청구 정책이 정한 회차 금액·납부일·청구 시점·주기다. 관리자가 쓴 정책을 사용자 경로가 같은 값으로 다시 계산한다. */
public record AdminBillingTerms(
        long rentPrice,
        long maintenanceFee,
        int paymentDay,
        AdminBillingTiming billingTiming,
        AdminRentChargeFrequency rentChargeFrequency) {

    /**
     * 계약·정책 쓰기는 납부 생성이 가능한 회차 합계까지만 허용한다. 일시납도 임대료 총액과 월 관리비가 함께 청구되는 회차가 있으므로 같은
     * 상한을 쓴다. 사용자 경로와 같은 오류로 거절해야 관리자 응답이 바뀌지 않는다.
     */
    public static void validateAmounts(Long rentPrice, Long maintenanceFee) {
        if (rentPrice == null) {
            throw AdminException.of(AdminErrorCode.TENANT_BILLING_AMOUNT_INVALID);
        }
        try {
            long rent = new AdminMoney(rentPrice).won();
            long maintenance = new AdminMoney(maintenanceFee == null ? 0L : maintenanceFee).won();
            // 각 항목을 먼저 제한했으므로 덧셈 자체는 long 범위를 넘지 않는다.
            new AdminMoney(rent + maintenance);
        } catch (IllegalArgumentException exception) {
            throw AdminException.of(AdminErrorCode.TENANT_BILLING_AMOUNT_INVALID);
        }
    }
}
