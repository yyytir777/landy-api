package com.landy.admin.application.dto;

import java.util.List;

/**
 * 선점 트랜잭션의 결과다.
 *
 * <p>{@code claimedCount}는 집어 든 outbox 행 수이고 {@code messages}는 그중 실제로 보낼 것이다. 알림이 지워졌거나 토큰이
 * 죽은 건은 선점 단계에서 {@code SKIPPED}로 끝나 메시지가 되지 않으므로 둘은 다르다.
 */
public record AdminDispatchClaim(int claimedCount, List<AdminDispatchMessage> messages, AdminDispatchResult result) {}
