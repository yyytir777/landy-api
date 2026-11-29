package com.landy.core.notification.infra;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.notification.application.device.SilentWakeupService;
import com.landy.core.notification.domain.event.FcmTokenDeactivatedEvent;
import com.landy.core.notification.domain.event.FcmTokenRegisteredEvent;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;

/**
 * silent wakeup 토픽 구독·해제를 트랜잭션 커밋 후 비동기로 처리한다.
 * FCM 토픽 관리 호출(외부 HTTP)이 DB 트랜잭션·커넥션을 점유하지 않도록 하기 위함이며,
 * 구독·해제 모두 best-effort다. 실패는 로그만 남기고 다음 등록/발송 주기에 자연 복구된다.
 *
 * 비동기 핸들러 간 토큰 단위 순서 보장이 없으므로 두 가지 보상을 둔다:
 * 구독 성공 후 활성 row가 없으면(그 사이 삭제됨) 구독을 되돌리고,
 * 해제 시점에 활성 row가 있으면(그 사이 재등록됨) 해제를 건너뛴다.
 * 남는 역전 창은 다음 토큰 등록(앱 실행) 시 upsert + 재구독으로 수렴한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SilentWakeupSubscriptionListener {

    private final SilentWakeupService silentWakeupService;
    private final FcmTokenRepository fcmTokenRepository;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(FcmTokenRegisteredEvent event) {
        if (event.platform() != Platform.ANDROID) {
            return;
        }
        try {
            if (!silentWakeupService.subscribe(event.token())) {
                return;
            }
            if (fcmTokenRepository.markSilentWakeupSubscribedByValue(event.token()) == 0) {
                // 구독 처리 중 토큰이 삭제·비활성화된 경우다. FCM 쪽 구독을 되돌려 상태를 수렴시킨다
                silentWakeupService.unsubscribe(event.token());
            }
        } catch (RuntimeException e) {
            log.warn("silent wakeup 구독 스냅샷 갱신 실패", e);
        }
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(FcmTokenDeactivatedEvent event) {
        if (event.platform() != Platform.ANDROID) {
            return;
        }
        try {
            // 이벤트 발행 후 같은 토큰이 재등록됐다면 새 구독을 유지한다
            if (fcmTokenRepository.existsByValueAndDeletedAtIsNull(event.token())) {
                return;
            }
            silentWakeupService.unsubscribe(event.token());
        } catch (RuntimeException e) {
            log.warn("silent wakeup 구독 해제 처리 실패", e);
        }
    }
}
