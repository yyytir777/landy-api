package com.landy.admin.domain.type;

/** 집수리 요청 분류다. {@code maintenance_requests.category} 저장값이자 관리자 필터·응답 값이며 상수를 core와 같게 둔다. */
public enum AdminMaintenanceCategory {
    CLEANING,
    PLUMBING,
    ELECTRICAL,
    WALLPAPER_FLOORING,
    APPLIANCE,
    OTHER
}
