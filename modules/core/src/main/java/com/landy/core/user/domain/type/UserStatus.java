package com.landy.core.user.domain.type;

public enum UserStatus {
    DRAFT, // 가입 중
    VERIFIED, // 전화번호 인증 완료
    ONBOARDED // 전화번호 인증 및 온보딩 완료
}
