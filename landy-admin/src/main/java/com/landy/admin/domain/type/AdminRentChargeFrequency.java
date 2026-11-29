package com.landy.admin.domain.type;

import java.time.YearMonth;

/** 임대료 청구 빈도다. 정형 저장 어휘와 회차 판정은 사용자 경로의 데이터 계약과 일치한다. */
public enum AdminRentChargeFrequency {
    MONTHLY,
    ONE_TIME;

    /** 월세는 계약 시작월 이후, 기간 일시납은 계약 시작월 한 번만 청구한다. */
    public boolean isPeriodStart(YearMonth anchorMonth, YearMonth billingMonth) {
        return this == MONTHLY ? !billingMonth.isBefore(anchorMonth) : billingMonth.equals(anchorMonth);
    }
}
