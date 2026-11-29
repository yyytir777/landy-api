package com.landy.admin.implementation;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 집수리 목록·정정 이력의 페이지 입력 범위다. 이 두 경로는 관리자 공통 Pageable(최대 2000)이 아니라 1-based 페이지 번호와 1~100
 * 크기를 직접 받아, 범위 밖이면 400 {@code QUERY_PARAM_INVALID}로 응답한다.
 */
public final class AdminMaintenancePaging {

    private AdminMaintenancePaging() {}

    /** 페이지 번호는 1 이상, 페이지 크기는 1~100만 허용해 조회 범위를 제한한다. */
    public static void validate(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
    }
}
