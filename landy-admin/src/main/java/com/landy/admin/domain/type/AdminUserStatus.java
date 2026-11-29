package com.landy.admin.domain.type;

/** {@code users.user_status} 저장값이자 관리자 회원 목록의 필터·응답 값이다. 상수를 core와 같게 둔다. */
public enum AdminUserStatus {
    DRAFT, // 가입 중
    VERIFIED, // 전화번호 인증 완료
    ONBOARDED // 전화번호 인증 및 온보딩 완료
}
