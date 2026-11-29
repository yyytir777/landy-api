package com.landy.core.notification.infra;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.notification.application.NotificationService;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.payment.domain.type.PaymentSource;

@ExtendWith(MockitoExtension.class)
class PaymentRecordedPushListenerTest {

    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private PaymentRecordedPushListener listener;

    @Test
    void handleIsolatesPaymentRecordedPushFailure() {
        PaymentRecordedEvent event = new PaymentRecordedEvent(10L, 20L, 30L, PaymentSource.BANK_AUTO);
        willThrow(new IllegalStateException("room not found"))
                .given(notificationService)
                .sendPaymentRecordedPush(event);

        assertThatNoException().isThrownBy(() -> listener.handle(event));

        verify(notificationService).sendPaymentRecordedPush(event);
    }
}
