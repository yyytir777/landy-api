package com.landy.admin.domain.type;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * 청구 월에 귀속된 임대료·관리비를 같은 주기 안에 낼지 한 주기 뒤에 낼지 정의한다.
 *
 * <p>{@code tenants}·{@code tenant_billing_policies}의 {@code billing_timing} 저장값이다. 관리자가 만든 납부 이력을 사용자
 * 경로가 같은 규칙으로 다시 계산하므로 상수와 납부 예정일 계산을 core와 같게 둔다.
 */
public enum AdminBillingTiming {
    PREPAID,
    POSTPAID;

    /** 계약 안에서 청구 회차가 발생하는지 판정할 기준일이다. 납부 시점과 무관하게 청구 월 안에 둔다. */
    public LocalDate calculateBillingReferenceDate(YearMonth billingMonth, int paymentDay) {
        return atPaymentDay(billingMonth, paymentDay);
    }

    /** 선불은 청구 월, 후불은 한 주기 뒤의 월에서 납부일을 월말 보정해 실제 납부 예정일을 계산한다. */
    public LocalDate calculateDueDate(
            YearMonth billingMonth, int paymentDay, AdminRentChargeFrequency rentChargeFrequency) {
        return atPaymentDay(billingMonth.plusMonths(dueMonthOffset(rentChargeFrequency)), paymentDay);
    }

    private int dueMonthOffset(AdminRentChargeFrequency rentChargeFrequency) {
        if (this == PREPAID) {
            return 0;
        }
        if (rentChargeFrequency != AdminRentChargeFrequency.MONTHLY) {
            // 사용자 경로의 납부일 알림이 당월·직전월 2후보만 검사하므로 월 주기를 넘는 후불은 생성 검증과 DB CHECK로
            // 금지된다. 이 방어는 금지가 뚫린 조합을 조용한 알림 누락 대신 즉시 실패로 바꾼다.
            throw new IllegalStateException("월 주기가 아닌 후불 청구는 지원하지 않습니다: " + rentChargeFrequency);
        }
        return 1;
    }

    private LocalDate atPaymentDay(YearMonth month, int paymentDay) {
        return month.atDay(Math.min(paymentDay, month.lengthOfMonth()));
    }
}
