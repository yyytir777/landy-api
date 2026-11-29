package com.landy.admin.domain.billing;

/**
 * 청구 라인의 대상이다. 주기가 다른 요금은 한 회차로 묶을 수 없으므로 라인으로 나뉜다.
 *
 * <p>저장하지 않는 계산 어휘라 저장값 어휘 패키지({@code domain.type})에 두지 않는다. 초기 납부의 임대료·관리비 배분이 이 구분을 따른다.
 */
public enum AdminChargeType {
    RENT,
    MAINTENANCE
}
