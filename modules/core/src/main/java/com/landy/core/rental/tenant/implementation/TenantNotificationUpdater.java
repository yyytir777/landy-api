package com.landy.core.rental.tenant.implementation;

import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationResponse;

/** 임차인 알림 설정은 발송 선점과 같은 행 잠금 안에서 소유권 확인 후 변경한다. */
@Component
@RequiredArgsConstructor
public class TenantNotificationUpdater {

    private final TenantRepository tenantRepository;

    /** 임차인을 잠그고 소유권을 확인한 뒤 임대인 알림 수신 설정만 변경한다. 계약 수정과 겹쳐 다른 속성을 오래된 값으로 덮지 않게 한다. */
    @Transactional
    public TenantNotificationResponse updateTenantNotification(
            Long userId, Long tenantId, TenantNotificationCommand command) {
        Tenant tenant = tenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        tenant.updateNotifyEnabled(command.notifyEnabled());

        return new TenantNotificationResponse(tenant.getTenantId(), tenant.getNotifyEnabled());
    }
}
