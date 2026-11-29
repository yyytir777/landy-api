package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자가 삭제되지 않은 계약이 없는 건물을 삭제한다. 모든 계약 유형의 등록 경합은 건물 행 잠금으로 막는다.
 *
 * <p>사용자 경로는 활성 건물이 최소 하나 있다고 전제하므로 마지막 건물은 지우지 않는다. 남은 호실과 건물·호실의 정기 지출을 함께
 * 정리하는 순서(건물 → 호실 → 정기 지출)는 사용자 경로의 건물 삭제와 같다.
 */
@Component
@RequiredArgsConstructor
public class AdminPropertyRemover {

    private final AdminPropertyRepository adminPropertyRepository;
    private final AdminTenantRepository adminTenantRepository;
    private final AdminRoomManager adminRoomManager;
    private final AdminRecurringExpenseTerminator adminRecurringExpenseTerminator;
    private final AdminManagementContactPropertyCleaner adminManagementContactPropertyCleaner;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 활성 건물을 잠근 뒤 마지막 건물(422)·임차인이 남은 건물(409)을 거절하고, 호실과 정기 지출을 정리한 뒤 soft delete한다. */
    @Transactional
    public void remove(Long propertyId) {
        AdminProperty property = adminPropertyRepository
                .findActiveByPropertyIdForUpdate(propertyId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND));
        if (!adminPropertyRepository.existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(
                property.getUserId(), propertyId)) {
            throw AdminException.of(AdminErrorCode.PROPERTY_LAST_UNDELETABLE);
        }
        if (adminTenantRepository.existsByPropertyIdAndDeletedAtIsNull(propertyId)) {
            throw AdminException.of(AdminErrorCode.PROPERTY_HAS_TENANTS);
        }
        adminRoomManager.deleteAllForProperty(propertyId);
        adminRecurringExpenseTerminator.endForProperty(propertyId);
        adminManagementContactPropertyCleaner.removeForProperty(propertyId);
        property.markDeleted(LocalDateTime.now(clock));
    }
}
