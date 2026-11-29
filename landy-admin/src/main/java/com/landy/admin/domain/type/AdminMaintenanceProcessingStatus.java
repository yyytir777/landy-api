package com.landy.admin.domain.type;

/** 운영자가 기록하는 처리 상태다. 요청·견적의 {@code processing_status} 저장값이자 관리자 응답 값이며 상수를 core와 같게 둔다. */
public enum AdminMaintenanceProcessingStatus {
    WAITING,
    DELAYED,
    REJECTED
}
