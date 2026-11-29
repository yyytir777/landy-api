package com.landy.admin.infra.fcm;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.implementation.AdminSilentWakeupSubscriptions;
import com.landy.admin.infra.persistence.AdminFcmTokenRepository;

/**
 * 관리자가 비활성화·삭제한 FCM 토큰의 silent wakeup 토픽 구독을 트랜잭션 커밋 후 비동기로 해제한다.
 *
 * <p>FCM 토픽 관리 호출(외부 HTTP)이 DB 트랜잭션·커넥션을 점유하지 않도록 커밋 뒤에 처리하고, 롤백되면 해제하지 않는다. 해제는
 * 사용자 경로의 기기 해제와 같은 best-effort다. 실패는 경고만 남기고 다음 등록·발송 주기에 자연 복구된다. 이벤트는 반드시 활성
 * 트랜잭션 안에서 발행해야 한다. 트랜잭션 밖에서 발행하면 이벤트가 버려진다.
 *
 * <p>비동기 핸들러 사이에 토큰 단위 순서 보장이 없으므로, 해제 시점에 같은 값의 활성 행이 있으면(그 사이 재등록됨) 새 구독을
 * 유지하려고 해제를 건너뛴다. silent wakeup은 Android만 구독하므로 다른 플랫폼은 아무것도 하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminSilentWakeupUnsubscribeListener {

    private final AdminSilentWakeupSubscriptions adminSilentWakeupSubscriptions;
    private final AdminFcmTokenRepository adminFcmTokenRepository;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(AdminFcmTokenDeactivatedEvent event) {
        if (event.platform() != AdminPlatform.ANDROID) {
            return;
        }
        try {
            // 이벤트 발행 후 같은 토큰이 재등록됐다면 새 구독을 유지한다
            if (adminFcmTokenRepository.existsByValueAndDeletedAtIsNull(event.token())) {
                return;
            }
            adminSilentWakeupSubscriptions.unsubscribe(event.token());
        } catch (RuntimeException e) {
            log.warn("silent wakeup 구독 해제 처리 실패", e);
        }
    }
}
