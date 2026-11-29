package com.landy.core.rental.alimtalk.application;

import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;

/**
 * 임대인이 요청한 알림톡이 저장됐음을 알린다. 커밋 이후에만 소비한다.
 *
 * <p>도메인 이벤트가 아니라 application 계층의 신호다. 도메인 상태 변화가 아니라 "확정된 메시지를 제출하라"는 지시를
 * 나르므로 {@code domain/event}가 아니라 여기에 둔다.
 *
 * <p>확정된 메시지를 그대로 실어 보낸다. 리스너가 다시 계산하면 임대인이 확인한 내용과 실제로 나가는 내용이 갈라질 수
 * 있고, 요청을 저장한 트랜잭션 안에서 이미 최신 청구로 계산했기 때문에 다시 계산할 이유도 없다.
 */
public record TenantAlimtalkRequestedEvent(Long alimtalkOutboxEventId, AlimtalkMessage message) {}
