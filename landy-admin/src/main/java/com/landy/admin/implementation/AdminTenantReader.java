package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminTenantRepository;

@Component
@RequiredArgsConstructor
public class AdminTenantReader {

    private final AdminTenantRepository adminTenantRepository;

    /** 상세 조회에 필요한 삭제되지 않은 임차인을 확보하고 누락을 업무 오류로 처리한다. */
    public AdminTenant requireActive(Long tenantId) {
        return adminTenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.TENANT_NOT_FOUND));
    }
}
