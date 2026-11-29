package com.landy.admin.domain.type;

/**
 * 집수리 요청의 진행 상태다. {@code maintenance_requests.status} 저장값이자 관리자 목록 필터·응답 값이다.
 *
 * <p>{@code DRAFT}는 관리자 목록에 나오지 않지만 필터 입력으로는 받는다. 상수를 core와 같게 둔다.
 */
public enum AdminMaintenanceRequestStatus {
    DRAFT,
    SUBMITTED,
    COLLECTING,
    CLOSED
}
