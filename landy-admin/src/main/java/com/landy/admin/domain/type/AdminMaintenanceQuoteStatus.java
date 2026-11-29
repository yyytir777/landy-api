package com.landy.admin.domain.type;

/** 업체 견적의 진행 상태다. {@code maintenance_quotes.status} 저장값이자 관리자 필터·응답 값이며 상수를 core와 같게 둔다. */
public enum AdminMaintenanceQuoteStatus {
    PENDING_DISPATCH,
    WAITING,
    RECEIVED,
    DECLINED,
    EXPIRED,
    CLOSED
}
