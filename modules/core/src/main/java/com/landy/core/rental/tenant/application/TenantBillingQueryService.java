package com.landy.core.rental.tenant.application;

import java.time.YearMonth;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.implementation.TenantBillingHistoryReader;
import com.landy.core.rental.tenant.implementation.TenantCollectionReader;
import com.landy.core.rental.tenant.implementation.TenantSummaryReader;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;

/** 임차인별 월별 청구 요약·미납 수납 현황·청구 이력을 같은 조회 진입점에 모은다. 계약 변경과 알림 설정은 TenantService가 맡는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TenantBillingQueryService implements TenantBillingQueryUseCase {

    private final TenantSummaryReader tenantSummaryReader;
    private final TenantCollectionReader tenantCollectionReader;
    private final TenantBillingHistoryReader tenantBillingHistoryReader;

    @Override
    public TenantSummaryResponse getTenantSummary(Long userId, Long tenantId, YearMonth billingMonth) {
        return tenantSummaryReader.getTenantSummary(userId, tenantId, billingMonth);
    }

    @Override
    public TenantCollectionResponse getTenantCollection(Long userId, Long tenantId) {
        return tenantCollectionReader.getTenantCollection(userId, tenantId);
    }

    @Override
    public TenantBillingListResponse getBillings(
            Long userId, Long tenantId, PageQuery pageQuery, boolean includeNextMonth) {
        return tenantBillingHistoryReader.getBillings(userId, tenantId, pageQuery, includeNextMonth);
    }
}
