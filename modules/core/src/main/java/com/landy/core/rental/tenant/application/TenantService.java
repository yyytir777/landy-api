package com.landy.core.rental.tenant.application;

import java.time.LocalDate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.implementation.TenantNotificationUpdater;
import com.landy.core.rental.tenant.implementation.TenantReader;
import com.landy.core.rental.tenant.implementation.TenantRegistrationManager;
import com.landy.core.rental.tenant.implementation.TenantRemover;
import com.landy.core.rental.tenant.implementation.TenantResponseAssembler;
import com.landy.core.rental.tenant.implementation.TenantUpdater;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantRoomAvailabilityResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;

/** 임차인 조회·등록·변경 업무를 조립한다. 계약 변경과 응답의 정책 적용월 조회는 같은 트랜잭션에서 끝낸다. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class TenantService implements TenantUseCase {

    private final TenantReader tenantReader;
    private final TenantRegistrationManager tenantRegistrationManager;
    private final TenantUpdater tenantUpdater;
    private final TenantRemover tenantRemover;
    private final TenantNotificationUpdater tenantNotificationUpdater;
    private final TenantResponseAssembler tenantResponseAssembler;

    @Override
    public TenantListResponse getTenants(Long userId, Long propertyId) {
        return tenantReader.getTenants(userId, propertyId);
    }

    @Override
    public TenantResponse getTenant(Long userId, Long tenantId) {
        return tenantReader.getTenant(userId, tenantId);
    }

    @Override
    public TenantRoomAvailabilityResponse getRoomAvailability(
            Long userId,
            Long propertyId,
            String roomNumber,
            LocalDate startDate,
            LocalDate endDate,
            Long excludeTenantId) {
        return tenantReader.getRoomAvailability(userId, propertyId, roomNumber, startDate, endDate, excludeTenantId);
    }

    @Transactional
    @Override
    public Long createTenant(Long userId, CreateTenantCommand command) {
        return tenantRegistrationManager.create(userId, command);
    }

    @Transactional
    @Override
    public UpdateTenantResponse updateTenant(Long userId, Long tenantId, UpdateTenantCommand command) {
        TenantUpdater.Result tenantUpdateResult = tenantUpdater.update(userId, tenantId, command);
        return tenantResponseAssembler.toUpdateTenantResponse(
                tenantUpdateResult.tenant(), tenantUpdateResult.roomName());
    }

    @Transactional
    @Override
    public void deleteTenant(Long userId, Long tenantId) {
        tenantRemover.remove(userId, tenantId);
    }

    @Transactional
    @Override
    public TenantNotificationResponse updateTenantNotification(
            Long userId, Long tenantId, TenantNotificationCommand command) {
        return tenantNotificationUpdater.updateTenantNotification(userId, tenantId, command);
    }
}
