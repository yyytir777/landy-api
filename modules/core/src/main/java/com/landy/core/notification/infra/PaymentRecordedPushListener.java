package com.landy.core.notification.infra;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.notification.application.NotificationService;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;

/** 결제 기록 이벤트를 소비해 확인 푸시를 트리거한다. 판정·조립 로직은 NotificationService에 있다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentRecordedPushListener {

    private final NotificationService notificationService;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(PaymentRecordedEvent event) {
        try {
            notificationService.sendPaymentRecordedPush(event);
        } catch (RuntimeException exception) {
            log.error(
                    "자동 납부 확인 알림 처리 실패: paymentId={}, userId={}, tenantId={}, source={}",
                    event.paymentId(),
                    event.userId(),
                    event.tenantId(),
                    event.source(),
                    exception);
        }
    }
}
