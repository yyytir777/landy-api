package com.landy.core.notification.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.PaymentRecordedNotificationContext;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.infra.persistence.NotificationRepository;

/**
 * 납부 확인 인앱 알림과 토큰별 outbox를 한 트랜잭션으로 적재한다.
 *
 * <p>별도 빈인 이유는 호출자인 {@link PaymentNotificationAppender}가 트랜잭션 없이 도는 이벤트 경로이기 때문이다.
 * 실제 FCM I/O는 이 커밋 <b>뒤에</b> 공용 dispatcher가 수행한다. 외부 왕복 동안 DB 커넥션을 붙들지 않는다.
 *
 * <p>FCM 토큰이 없으면 outbox 없이 인앱 알림만 남는다. 알림함에서는 확인할 수 있어야 하기 때문이다.
 */
@Component
@RequiredArgsConstructor
public class PaymentRecordedNotificationRecorder {

    private static final String TITLE = "납부 확인";

    private final NotificationRepository notificationRepository;
    private final NotificationOutboxWriter notificationOutboxWriter;
    private final Clock clock;

    /** 자동 납부 확인 알림과 활성 토큰별 outbox를 한 트랜잭션에 저장해 알림만 남고 발송 예약이 누락되지 않게 한다. */
    @Transactional
    public List<NotificationOutboxEvent> record(PaymentRecordedNotificationContext context) {
        Notification newNotification = createNotification(context);
        Notification notification = notificationRepository.save(newNotification);
        PushContent pushContent = pushContent(context, notification);
        return notificationOutboxWriter.writeForActiveTokens(notification, pushContent);
    }

    /** 확인된 납부 대상의 표시명·청구명을 이용해 임대인에게 보여 줄 자동 기록 알림을 만든다. */
    private Notification createNotification(PaymentRecordedNotificationContext context) {
        LocalDateTime now = LocalDateTime.now(clock);
        return Notification.builder()
                .userId(context.userId())
                .tenantId(context.tenantId())
                .title(TITLE)
                .content(context.displayLabel() + " " + context.chargeLabel() + "가 입금되어 자동 기록됐어요.")
                .type(NotificationType.PAYMENT_RECORDED)
                .targetDate(now.toLocalDate())
                .sentAt(now)
                .build();
    }

    /** 앱이 납부 상세로 이동할 수 있도록 payload에 paymentId·tenantId를 싣고 생성 시점 문구를 스냅샷한다. */
    private PushContent pushContent(PaymentRecordedNotificationContext context, Notification notification) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("type", NotificationType.PAYMENT_RECORDED.name());
        data.put("notificationId", notification.getNotificationId().toString());
        data.put("paymentId", context.paymentId().toString());
        data.put("tenantId", context.tenantId().toString());
        return PushContent.builder()
                .title(notification.getTitle())
                .body(notification.getContent())
                .data(Map.copyOf(data))
                .build();
    }
}
