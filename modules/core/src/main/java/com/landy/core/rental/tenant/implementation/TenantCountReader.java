package com.landy.core.rental.tenant.implementation;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.infra.persistence.TenantRepository;

/** 세입자 목록과 같은 기준으로 사용자가 보유한 전체 등록 건수를 조회한다. */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class TenantCountReader {

    private final TenantRepository tenantRepository;

    /**
     * 계약 기간이나 건물 필터 없이 soft delete되지 않은 등록만 센다. 활성 계정의 등록이 없으면 0이며,
     * 탈퇴했거나 없는 계정은 값을 반환하지 않아 탈퇴 전 분석 속성을 보존한다.
     */
    public Optional<Long> findRegisteredTenantCount(Long userId) {
        return tenantRepository.findRegisteredTenantCountByActiveUserId(userId);
    }
}
