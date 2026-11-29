package com.landy.admin.global.auth;

/**
 * 관리자 인증이 남기는 요청 속성 이름이다.
 *
 * <p>사용자 API 인증과 다른 이름을 써서 한쪽 인증 결과가 다른 쪽 handler 인자로 섞이지 않게 한다.
 */
public final class AdminRequestAttributes {

    /** 인증을 통과한 관리자 사용자 ID(Long)다. */
    public static final String ADMIN_USER_ID = AdminRequestAttributes.class.getName() + ".ADMIN_USER_ID";

    private AdminRequestAttributes() {}
}
