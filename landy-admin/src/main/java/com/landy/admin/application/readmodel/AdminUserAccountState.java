package com.landy.admin.application.readmodel;

/** 사용자 목록의 탈퇴 행 포함 범위다. 가입 상태와 별개이며 인증·운영 대상의 활성 조건은 바꾸지 않는다. */
public enum AdminUserAccountState {
    ACTIVE,
    WITHDRAWN,
    ALL
}
