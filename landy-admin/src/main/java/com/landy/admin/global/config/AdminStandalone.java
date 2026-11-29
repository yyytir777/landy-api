package com.landy.admin.global.config;

/**
 * 관리자 단독 실행 여부 설정이다.
 *
 * <p>관리자 실행 진입점({@code AdminApplication})만 {@value #PROPERTIES_RESOURCE}를 읽어 이 값을 켠다. 통합 실행은 그 진입점을
 * 스캔하지 않으므로 값이 없다. 단독 실행에서만 관리자 접근 로그가 모든 경로를 맡고, handler 없는 오류를 관리자 처리기가 변환한다.
 */
public final class AdminStandalone {

    public static final String PROPERTY = "landy.admin.standalone";

    public static final String PROPERTIES_RESOURCE = "classpath:landy-admin-standalone.properties";

    private AdminStandalone() {}
}
