package com.landy.admin.domain.type;

/** 운영자가 업체에 견적 요청을 전달한 수단이다. 저장값은 enum 이름이며 관리자 견적 기록만 쓴다. */
public enum MaintenanceDeliveryChannel {
    PHONE,
    SMS,
    MESSENGER,
    OTHER
}
