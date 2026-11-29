package com.landy.core.global.account;

/**
 * 한 bounded context가 소유한 사용자 데이터를 탈퇴 정책에 따라 정리하는 lifecycle port다.
 */
public interface UserDataLifecycle {

    String context();

    void deleteForUser(Long userId);
}
