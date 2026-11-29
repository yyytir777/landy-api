package com.landy.core.rental.property.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contact.implementation.ManagementContactPropertyCleaner;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 미삭제 계약이 없는 건물을 삭제하며, 모든 계약 유형의 생성 경합은 건물 행 잠금으로 차단한다. */
@Component
@RequiredArgsConstructor
public class PropertyRemover {

    private final PropertyRepository propertyRepository;
    private final TenantRepository tenantRepository;
    private final RoomManager roomManager;
    private final Clock clock;
    private final RecurringExpenseManager recurringExpenseManager;
    private final ManagementContactPropertyCleaner managementContactPropertyCleaner;

    /** 마지막 건물이나 임차인이 남은 건물의 삭제를 막고, 삭제 가능한 건물의 호실·정기지출을 함께 정리한 뒤 soft delete한다. */
    @Transactional
    public void remove(Long userId, Long propertyId) {
        Property property = load(propertyId);
        assertOwner(userId, property);
        if (!propertyRepository.existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(property.getUserId(), propertyId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_LAST_UNDELETABLE);
        }
        if (tenantRepository.existsByPropertyIdAndDeletedAtIsNull(propertyId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_HAS_TENANTS);
        }
        roomManager.deleteAllForProperty(propertyId);
        recurringExpenseManager.endForProperty(propertyId);
        managementContactPropertyCleaner.removeForProperty(propertyId);
        property.markDeleted(LocalDateTime.now(clock));
    }

    /** 삭제 대상 활성 건물을 잠금 조회해 건물 단위로 조율하는 변경 경로와 삭제 검증을 직렬화한다. */
    private Property load(Long propertyId) {
        return propertyRepository
                .findActiveByPropertyIdForUpdate(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
    }

    /** 잠금 조회한 건물이 요청 소유자의 것인지 확인해 타인 건물을 삭제하지 않게 한다. */
    private void assertOwner(Long userId, Property property) {
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }
}
