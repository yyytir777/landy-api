package com.landy.admin.application.dto;

import com.landy.admin.domain.vo.AdminPushMessage;

/**
 * 선점한 outbox 한 건을 FCM에 보낼 형태로 스냅샷한 값이다.
 *
 * <p>선점 트랜잭션이 끝난 뒤 외부 호출과 결과 기록이 이어지므로 엔티티를 들고 나가지 않고 필요한 값만 복사한다. 결과를 되돌려
 * 기록할 때 {@code outboxId}로 행을 다시 잠근다.
 */
public record AdminDispatchMessage(Long outboxId, String tokenValue, AdminPushMessage content) {}
