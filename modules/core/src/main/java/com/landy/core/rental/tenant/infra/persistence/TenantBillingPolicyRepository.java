package com.landy.core.rental.tenant.infra.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;

@Repository
public interface TenantBillingPolicyRepository extends JpaRepository<TenantBillingPolicy, Long> {

    /** 기준 월 이하에서 가장 최근에 적용된 활성 청구 정책을 조회한다. */
    Optional<TenantBillingPolicy>
            findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                    Long tenantId, LocalDate effectiveFromMonth);

    Optional<TenantBillingPolicy> findByTenantIdAndEffectiveFromMonthAndDeletedAtIsNull(
            Long tenantId, LocalDate effectiveFromMonth);

    /** 정책 변경 시 기준 월보다 뒤에 예약된 활성 정책을 시간순으로 조회한다. 동일 기준 월 정책은 갱신 대상이므로 제외한다. */
    List<TenantBillingPolicy>
            findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                    Long tenantId, LocalDate effectiveFromMonth);

    /** 수익 요약은 삭제된 계약도 대상이지만, 계약 삭제가 청구 정책을 보존하므로 활성 정책만 읽으면 된다. */
    List<TenantBillingPolicy> findAllByTenantIdInAndDeletedAtIsNull(List<Long> tenantIds);
}
