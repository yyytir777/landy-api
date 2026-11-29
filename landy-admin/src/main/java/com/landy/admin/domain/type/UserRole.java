package com.landy.admin.domain.type;

/** users.role 값이다. 사용자 경로는 역할을 읽지 않으므로 관리자 인가를 소유한 landy-admin만 매핑한다. */
public enum UserRole {
    USER,
    ADMIN
}
