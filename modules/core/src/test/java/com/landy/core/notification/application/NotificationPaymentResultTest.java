package com.landy.core.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.notification.application.dto.PaymentRecordedNotificationContext;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.implementation.PaymentNotificationAppender;
import com.landy.core.notification.implementation.PaymentRecordedNotificationRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;

@ExtendWith(MockitoExtension.class)
class NotificationPaymentResultTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private RoomNameResolver roomNameResolver;

    @Mock
    private PaymentRecordedNotificationRecorder notificationRecorder;

    @Mock
    private NotificationOutboxDispatcher notificationDispatcher;

    @Test
    void convertsLegacyTenantEventWithoutChangingMessageInput() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant(true)));
        given(roomNameResolver.resolve(1L)).willReturn("101");

        service().sendPaymentRecordedPush(event(PaymentSource.BANK_AUTO));

        ArgumentCaptor<PaymentRecordedNotificationContext> captor =
                ArgumentCaptor.forClass(PaymentRecordedNotificationContext.class);
        verify(notificationRecorder).record(captor.capture());
        assertThat(captor.getValue())
                .isEqualTo(PaymentRecordedNotificationContext.forTenant(1L, 10L, 100L, "101호 홍길동님", "임대료"));
    }

    @Test
    void monthlyParkingUsesExistingPaymentIdsAndDoesNotRequireVehicleNumber() {
        Tenant parking = TenantFixture.builder()
                .tenantId(10L)
                .contractType(ContractType.PARKING)
                .build();
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(parking));
        given(roomNameResolver.resolve(1L)).willReturn("주차");
        service().sendPaymentRecordedPush(event(PaymentSource.BANK_AUTO));
        verify(notificationRecorder)
                .record(PaymentRecordedNotificationContext.forTenant(1L, 10L, 100L, "주차 홍길동님", "주차비"));
    }

    @Test
    void skipsManualPaymentBeforeLoadingTenant() {
        service().sendPaymentRecordedPush(event(PaymentSource.MANUAL));

        verifyNoInteractions(tenantRepository, roomNameResolver, notificationRecorder);
        verify(notificationDispatcher).dispatchSpecific(List.of());
    }

    @Test
    void skipsTenantWithNotificationsDisabled() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant(false)));

        service().sendPaymentRecordedPush(event(PaymentSource.BANK_AUTO));

        verify(notificationRecorder, never()).record(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void skipsMissingTenantWithoutCreatingNotification() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.empty());

        service().sendPaymentRecordedPush(event(PaymentSource.BANK_AUTO));

        verifyNoInteractions(roomNameResolver, notificationRecorder);
        verify(notificationDispatcher).dispatchSpecific(List.of());
    }

    @Test
    void dispatchesOnlyTheOutboxItJustCreated() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant(true)));
        given(roomNameResolver.resolve(1L)).willReturn("101");
        List<NotificationOutboxEvent> created = List.of(NotificationOutboxEvent.builder()
                .notificationId(7L)
                .userId(1L)
                .fcmTokenId(2L)
                .tokenValue("token")
                .build());
        given(notificationRecorder.record(any())).willReturn(created);

        service().sendPaymentRecordedPush(event(PaymentSource.BANK_AUTO));

        // 대기 중인 다른 알림을 끌어오지 않는다.
        InOrder order = inOrder(notificationRecorder, notificationDispatcher);
        order.verify(notificationRecorder).record(any());
        order.verify(notificationDispatcher).dispatchSpecific(created);
    }

    private NotificationService service() {
        return new NotificationService(
                org.mockito.Mockito.mock(com.landy.core.notification.implementation.inbox.NotificationReader.class),
                org.mockito.Mockito.mock(com.landy.core.notification.implementation.inbox.NotificationUpdater.class),
                new PaymentNotificationAppender(
                        new com.landy.core.notification.implementation.PaymentNotificationReader(
                                tenantRepository, roomNameResolver),
                        notificationRecorder),
                notificationDispatcher);
    }

    private PaymentRecordedEvent event(PaymentSource source) {
        return new PaymentRecordedEvent(100L, 1L, 10L, source);
    }

    private Tenant tenant(boolean notifyEnabled) {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .notifyEnabled(notifyEnabled)
                .build();
    }
}
