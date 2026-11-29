package com.landy.apis.rental.tenant.presentation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;

/** @deprecated 신규 계약 API와 rentChargeFrequency의 MONTHLY·ONE_TIME을 사용한다. */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public enum LegacyRentBillingCycle {
    MONTHLY,
    YEARLY;

    /** 기존 연세 입력을 단일 청구 업무 값으로 변환한다. */
    public ExternalBillingCycle toCanonical() {
        return switch (this) {
            case MONTHLY -> ExternalBillingCycle.MONTHLY;
            case YEARLY -> ExternalBillingCycle.ONE_TIME;
        };
    }

    /** 동일 업무 결과를 구 앱이 이해하는 청구 주기 어휘로 투영한다. */
    public static LegacyRentBillingCycle from(ExternalBillingCycle cycle) {
        if (cycle == null) {
            return null;
        }
        return switch (cycle) {
            case MONTHLY -> MONTHLY;
            case ONE_TIME -> YEARLY;
        };
    }
}
