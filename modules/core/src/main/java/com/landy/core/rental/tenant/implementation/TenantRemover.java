package com.landy.core.rental.tenant.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.event.ContractDeletedEvent;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 계약과 월주차의 전용 Room을 삭제한다. 계약 유형과 무관하게 청구 정책·납부는 과거 이력으로 보존한다. */
@Component
@RequiredArgsConstructor
public class TenantRemover {

    private final TenantRepository tenantRepository;
    private final RoomRepository roomRepository;
    private final Clock clock;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final RecurringExpenseManager recurringExpenseManager;

    /** 소유자의 계약만 삭제하고, 삭제가 커밋된 뒤 임대인의 세입자 수 등 후속 상태를 갱신할 수 있도록 알린다. */
    @Transactional
    public void remove(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        tenant.markDeleted(deletedAt);
        if (tenant.isParkingContract()) {
            if (!tenantRepository.existsByRoomIdAndDeletedAtIsNull(tenant.getRoomId())) {
                roomRepository
                        .findByIdForUpdate(tenant.getRoomId())
                        .filter(room -> !room.isDeleted())
                        .ifPresent(room -> {
                            recurringExpenseManager.endForRoom(room.getRoomId());
                            room.markDeleted(deletedAt);
                        });
            }
        }
        applicationEventPublisher.publishEvent(new ContractDeletedEvent(tenant.getTenantId(), tenant.getUserId()));
    }
}
