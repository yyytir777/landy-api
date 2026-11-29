package com.landy.batch.notification.implementation.send;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.notification.infra.batch.persistence.NotificationOutboxAuditRepository;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;

/**
 * 발송 창이 닫힌 뒤에도 끝나지 않은 알림 outbox가 남았는지 센다.
 *
 * <p>기록을 맡는 {@link NotificationOutboxRecorder}와 나눈 이유는 여기가 읽기 전용이기 때문이다. 점검이 상태를
 * 바꾸는 쪽에 섞이면 "세는 김에 다시 넣자"가 자연스러워 보이는데, 주기적 재투입은 이 브랜치가 걷어낸 sweeper다.
 *
 * <p>조치는 어드민 requeue + 재발송이다. 그 판단은 사람이 한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class NotificationOutboxAudit {

    private final NotificationOutboxAuditRepository notificationOutboxAuditRepository;

    /** 기준 시각보다 오래 갱신되지 않은 미종결 푸시를 재시도 잔여 횟수와 무관하게 센다. 운영 점검용 집계이며 상태 변경이나 재발송은 하지 않는다. */
    public long countUnresolvedBefore(LocalDateTime before) {
        return notificationOutboxAuditRepository.countUnresolvedBefore(before);
    }
}
