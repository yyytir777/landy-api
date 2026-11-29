package com.landy.admin.domain.billing;

/** 한 귀속월에 청구되는 요금 라인 하나다. 저장하지 않으며 청구 조건에서 파생한다. */
public record AdminChargeLine(AdminChargeType chargeType, long amount) {}
