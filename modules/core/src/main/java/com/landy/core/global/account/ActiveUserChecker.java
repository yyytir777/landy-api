package com.landy.core.global.account;

/** 다른 업무가 사용자 엔티티를 참조하지 않고 활성 계정을 요구하는 경계다. */
public interface ActiveUserChecker {

    /** 활성 여부만 확인하며 사용자 행을 잠그지 않는다. */
    void requireActiveUser(Long userId);
}
