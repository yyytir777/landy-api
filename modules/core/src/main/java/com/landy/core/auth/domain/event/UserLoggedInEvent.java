package com.landy.core.auth.domain.event;

/** 인증된 사용자의 로그인용 토큰 발급과 저장이 완료되었음을 알린다. */
public record UserLoggedInEvent(Long userId) {}
