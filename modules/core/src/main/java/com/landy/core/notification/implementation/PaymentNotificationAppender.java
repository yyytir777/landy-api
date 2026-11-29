package com.landy.core.notification.implementation;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.PaymentRecordedNotificationContext;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.payment.domain.type.PaymentSource;

/** 자동 납부 중 알림 대상만 골라 인앱 알림과 발송 예약을 적재한다. 대상이 없으면 조회·쓰기 단계를 중단한다. */
@Component
@RequiredArgsConstructor
public class PaymentNotificationAppender {

    private final PaymentNotificationReader paymentReader;
    private final PaymentRecordedNotificationRecorder notificationRecorder;

    /** 수동 납부는 조회 전에 제외하고, 토큰이 없어도 대상 임차인의 인앱 알림은 저장한다. */
    public List<NotificationOutboxEvent> append(PaymentRecordedEvent event) {
        if (event.source() != PaymentSource.BANK_AUTO) {
            return List.of();
        }
        Optional<PaymentRecordedNotificationContext> context = paymentReader.find(event);
        if (context.isEmpty()) {
            return List.of();
        }
        // 별도 recorder의 프록시를 통과해 알림과 outbox를 함께 커밋한 뒤 반환한다.
        return notificationRecorder.record(context.get());
    }
}
