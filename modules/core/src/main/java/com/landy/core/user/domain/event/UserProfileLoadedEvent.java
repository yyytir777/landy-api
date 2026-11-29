package com.landy.core.user.domain.event;

/** 로그인된 사용자가 본인 정보를 조회했음을 알린다. 저장된 세션을 복원하는 조회도 포함한다. */
public record UserProfileLoadedEvent(Long userId) {}
