package com.landy.core.auth.implementation;

/** 로그아웃 시 인증 모듈이 기기별 세션 자원을 정리하기 위한 출력 포트다. */
public interface AuthDeviceSessionCleaner {

    /**
     * 로그아웃한 사용자의 모든 기기 푸시 등록을 해제해 이전 세션으로 알림이 전달되지 않게 한다.
     */
    void deleteAllFcmTokens(Long userId);
}
