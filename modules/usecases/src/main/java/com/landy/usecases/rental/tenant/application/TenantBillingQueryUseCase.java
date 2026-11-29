package com.landy.usecases.rental.tenant.application;

import java.time.YearMonth;

import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;

/** 본인 임차인의 월별 청구 요약·미납 수납 현황·청구 이력을 조회하는 공개 계약이다. */
public interface TenantBillingQueryUseCase {

    /** 임차인의 선택 귀속월 청구·납부 요약을 조회하는 진입점이다. 기간·권한 검증과 금액 계산은 전용 Reader에서 수행한다. */
    TenantSummaryResponse getTenantSummary(Long userId, Long tenantId, YearMonth billingMonth);

    /** 임차인의 현재 전체 미수금을 조회하도록 위임해 특정 월 요약과 누적 수납 현황을 구분한다. */
    TenantCollectionResponse getTenantCollection(Long userId, Long tenantId);

    /** 계약의 회차별 청구·납부 이력을 조회한다. 옵션으로 다음 귀속월까지 확장하며 실제 미래 선납은 항상 보존한다. */
    TenantBillingListResponse getBillings(Long userId, Long tenantId, PageQuery pageQuery, boolean includeNextMonth);
}
