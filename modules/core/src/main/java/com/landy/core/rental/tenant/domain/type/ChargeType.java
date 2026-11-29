package com.landy.core.rental.tenant.domain.type;

/**
 * 청구 라인의 대상이다. 주기가 다른 요금은 한 회차로 묶을 수 없으므로 라인으로 나뉜다.
 *
 * <p>연세 전용 어휘가 아니다. 납부의 임대료·관리비 배분은 모든 계약에서 이 어휘로 표현되며,
 * 현재 연 주기 계약에서만 라인이 갈라지는 것은 두 요금의 주기가 다르기 때문이다.
 */
public enum ChargeType {
    RENT,
    MAINTENANCE
}
