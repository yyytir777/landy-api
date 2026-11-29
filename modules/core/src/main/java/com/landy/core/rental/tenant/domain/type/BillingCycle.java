package com.landy.core.rental.tenant.domain.type;

import java.time.YearMonth;

/** 임대료가 청구되는 주기다. 관리비는 분리 청구 시 항상 월 주기로 고정한다. */
public enum BillingCycle {
    MONTHLY,
    ONE_TIME;

    /** 앵커월(계약 시작월) 기준으로 이 귀속월에 임대료 회차가 시작되는지 판정한다. */
    public boolean isPeriodStart(YearMonth anchorMonth, YearMonth billingMonth) {
        return this == MONTHLY ? !billingMonth.isBefore(anchorMonth) : billingMonth.equals(anchorMonth);
    }
}
