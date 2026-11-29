package com.landy.core.notification.application.dto;

import java.util.List;

/**
 * 선점 트랜잭션의 결과다.
 *
 * <p>{@code claimedCount}는 집어 든 outbox 행 수이고 {@code messages}는 그중 실제로 보낼 것이다. 둘은 다르다.
 * 알림이 지워졌거나 토큰이 죽은 건은 선점 단계에서 {@code SKIPPED}로 끝나 메시지가 되지 않는다. 발송 Step은
 * "더 남았는가"를 {@code claimedCount}로 판단하므로 이 구분이 필요하다.
 */
public record DispatchClaim(int claimedCount, List<DispatchMessage> messages, DispatchResult result) {}
