package com.landy.admin.domain.billing;

import java.time.LocalDate;

/** 적용 시작월이 있는 청구 조건이다. 저장하지 않은 계약 기본 조건은 정책 ID가 없다. */
public record AdminEffectiveBillingTerms(Long policyId, LocalDate effectiveFromMonth, AdminBillingTerms terms) {}
