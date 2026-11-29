package com.landy.admin.domain.type;

/** {@code users.provider} 저장값이자 관리자 회원 목록의 필터·응답 값이다. 사용자 경로와 같은 행을 읽으므로 상수를 core와 같게 둔다. */
public enum AdminOAuthProvider {
    KAKAO,
    GOOGLE,
    APPLE
}
