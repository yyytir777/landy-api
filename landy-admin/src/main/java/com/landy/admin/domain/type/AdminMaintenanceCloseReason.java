package com.landy.admin.domain.type;

/** 집수리 요청이 닫힌 사유다. {@code maintenance_requests.close_reason} 저장값이며 상수를 core와 같게 둔다. */
public enum AdminMaintenanceCloseReason {
    MANUAL,
    DEADLINE,
    REJECTED
}
