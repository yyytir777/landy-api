package com.landy.core.usage.domain.type;

/** 동일 업무의 재시도와 늦은 결과가 무료 횟수를 두 번 변경하지 못하게 한다. */
public enum UsageReservationStatus {
    RESERVED,
    CONSUMED,
    RELEASED
}
