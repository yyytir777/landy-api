package com.landy.admin.application.dto;

import java.util.List;

/** 커밋된 관리자 알림의 식별자와 즉시 발송할 토큰별 outbox 식별자 목록이다. 발송은 이 목록의 행만 다시 잠가 선점한다. */
public record AdminCreatedCustomNotification(Long notificationId, List<Long> outboxIds) {}
