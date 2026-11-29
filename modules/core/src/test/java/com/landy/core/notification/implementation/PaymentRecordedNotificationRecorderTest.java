package com.landy.core.notification.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.notification.application.dto.PaymentRecordedNotificationContext;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.infra.persistence.NotificationRepository;

@ExtendWith(MockitoExtension.class)
class PaymentRecordedNotificationRecorderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-20T01:00:00Z"), ZoneId.of("Asia/Seoul"));

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationOutboxWriter notificationOutboxWriter;

    @Test
    void savesInAppNotificationAndSnapshotsPayloadOnTheOutbox() {
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification saved = invocation.getArgument(0);
            org.springframework.test.util.ReflectionTestUtils.setField(saved, "notificationId", 7L);
            return saved;
        });

        recorder().record(context("101호 홍길동님", "임대료"));

        ArgumentCaptor<Notification> notification = ArgumentCaptor.forClass(Notification.class);
        ArgumentCaptor<PushContent> pushContent = ArgumentCaptor.forClass(PushContent.class);
        verify(notificationOutboxWriter).writeForActiveTokens(notification.capture(), pushContent.capture());
        assertThat(notification.getValue()).satisfies(saved -> {
            assertThat(saved.getTitle()).isEqualTo("납부 확인");
            assertThat(saved.getContent()).isEqualTo("101호 홍길동님 임대료가 입금되어 자동 기록됐어요.");
            assertThat(saved.getType()).isEqualTo(NotificationType.PAYMENT_RECORDED);
        });
        // 앱이 납부 상세로 이동할 수 있어야 하므로 payload 키가 계약이다.
        assertThat(pushContent.getValue().data())
                .containsEntry("type", "PAYMENT_RECORDED")
                .containsEntry("notificationId", "7")
                .containsEntry("paymentId", "100")
                .containsEntry("tenantId", "10");
    }

    private PaymentRecordedNotificationContext context(String displayLabel, String chargeLabel) {
        return PaymentRecordedNotificationContext.forTenant(1L, 10L, 100L, displayLabel, chargeLabel);
    }

    private PaymentRecordedNotificationRecorder recorder() {
        return new PaymentRecordedNotificationRecorder(notificationRepository, notificationOutboxWriter, CLOCK);
    }
}
