package com.landy.core.rental.tenant.domain.type;

/** 한 귀속월에 청구되는 요금 라인 하나다. 저장하지 않으며 청구 정책에서 파생한다. */
public record ChargeLine(ChargeType chargeType, long amount) {}
