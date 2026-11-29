package com.landy.admin.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자가 정한 세입자별 납부일 알림톡 수신 설정을 저장한다.
 *
 * <p>계약 수정·삭제와 겹쳐 오래된 엔티티가 금액이나 삭제 상태를 덮지 않도록 사용자 경로의 설정 변경과 같은 임차인 행 잠금을 잡는다.
 * 계약이 끝났거나 이번 회차 청구액이 0원이어도 막지 않는다. 실제 발송 자격은 발송 시점 판정이 단독으로 소유한다.
 */
@Component
@RequiredArgsConstructor
public class AdminTenantDueAlimtalkWriter {

    private final AdminTenantRepository adminTenantRepository;

    /** 활성 임차인을 잠그고 납부일 알림톡 수신 설정을 바꾼다. 삭제된 임차인이면 404다. */
    @Transactional
    public void updateDueAlimtalk(Long tenantId, Boolean dueAlimtalkEnabled) {
        AdminTenant tenant = adminTenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.TENANT_NOT_FOUND));
        tenant.updateDueAlimtalkEnabled(dueAlimtalkEnabled);
    }
}
