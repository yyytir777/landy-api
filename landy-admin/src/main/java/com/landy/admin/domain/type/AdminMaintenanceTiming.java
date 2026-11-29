package com.landy.admin.domain.type;

/** 사용자가 고른 희망 시기다. {@code maintenance_requests.preferred_timing} 저장값이자 관리자 응답 값이며 상수를 core와 같게 둔다. */
public enum AdminMaintenanceTiming {
    ASAP,
    THIS_WEEK,
    NEXT_WEEK,
    FLEXIBLE
}
