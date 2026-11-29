package com.landy.admin.domain.billing;

import java.time.LocalDate;
import java.time.YearMonth;

/** 청구 계산에 쓰는 계약 기간이다. 종료일이 없으면 무기한이며 시작월이 연 단위 회차의 앵커월이다. */
public record AdminBillingContractPeriod(LocalDate startDate, LocalDate endDate) {

    public YearMonth anchorMonth() {
        return YearMonth.from(startDate);
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(startDate) && (endDate == null || !date.isAfter(endDate));
    }
}
