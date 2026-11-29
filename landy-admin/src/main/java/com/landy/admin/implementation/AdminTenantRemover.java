package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.event.AdminContractDeletedEvent;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminRoomRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자가 임차인 계약을 삭제하고, 월주차 계약이면 더 이상 쓰지 않는 전용 호실과 그 정기 지출을 함께 정리한다.
 *
 * <p>계약 유형과 무관하게 청구 정책·납부·메모·알림톡은 과거 이력으로 보존한다. 사용자 경로의 계약 삭제와 같은 잠금 순서(임차인 →
 * 호실 → 정기 지출 최초 규칙)와 같은 데이터 변경을 쓴다.
 */
@Component
@RequiredArgsConstructor
public class AdminTenantRemover {

    private final AdminTenantRepository adminTenantRepository;
    private final AdminRoomRepository adminRoomRepository;
    private final AdminRecurringExpenseTerminator adminRecurringExpenseTerminator;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 활성 임차인을 잠그고 soft delete한다. 월주차 계약이면 삭제를 반영한 뒤 같은 호실에 활성 계약이 남지 않았을 때만 호실을 잠가
     * 정기 지출을 종료하고 호실을 지운다. 삭제가 커밋된 뒤 임대인의 세입자 수를 다시 맞추도록 알린다.
     */
    @Transactional
    public void remove(Long tenantId) {
        AdminTenant tenant = adminTenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.TENANT_NOT_FOUND));
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        tenant.markDeleted(deletedAt);
        if (tenant.isParkingContract()) {
            // 존재 확인 조회가 방금 표시한 삭제를 먼저 반영하므로 이 계약 자신은 남은 계약으로 세지 않는다.
            if (!adminTenantRepository.existsByRoomIdAndDeletedAtIsNull(tenant.getRoomId())) {
                adminRoomRepository
                        .findByIdForUpdate(tenant.getRoomId())
                        .filter(room -> !room.isDeleted())
                        .ifPresent(room -> {
                            adminRecurringExpenseTerminator.endForRoom(room.getRoomId());
                            room.markDeleted(deletedAt);
                        });
            }
        }
        applicationEventPublisher.publishEvent(new AdminContractDeletedEvent(tenant.getTenantId(), tenant.getUserId()));
    }
}
