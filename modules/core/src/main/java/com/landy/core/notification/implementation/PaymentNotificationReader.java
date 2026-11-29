package com.landy.core.notification.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.PaymentRecordedNotificationContext;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.TenantDisplayLabel;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;

/** 납부 이벤트의 현재 알림 자격과 표시 문구에 필요한 원천 데이터를 읽는다. */
@Component
@RequiredArgsConstructor
public class PaymentNotificationReader {

    private final TenantRepository tenantRepository;
    private final RoomNameResolver roomNameResolver;

    /** 활성 상태이고 알림이 켜진 임차인에 대해서만 자동 납부 알림의 표시 정보를 준비한다. 대상이 사라졌거나 알림이 꺼졌으면 후속 적재를 생략하게 한다. */
    public java.util.Optional<PaymentRecordedNotificationContext> find(PaymentRecordedEvent event) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(event.tenantId())
                .orElse(null);
        if (tenant == null || !tenant.isNotifyEnabled()) return java.util.Optional.empty();
        String roomName = roomNameResolver.resolve(tenant.getRoomId());
        String displayLabel = TenantDisplayLabel.subject(tenant, roomName);
        String chargeLabel = TenantDisplayLabel.charge(tenant);
        PaymentRecordedNotificationContext notificationContext = PaymentRecordedNotificationContext.forTenant(
                event.userId(), event.tenantId(), event.paymentId(), displayLabel, chargeLabel);
        return java.util.Optional.of(notificationContext);
    }
}
