package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.admin.domain.entity.AdminTenantBillingPolicy;

/** 관리자 계약 등록·수정이 쓰는 청구 정책 이력 저장소다. 정책 행은 임차인 행 잠금 아래에서만 바꾼다. */
public interface AdminTenantBillingPolicyRepository extends JpaRepository<AdminTenantBillingPolicy, Long> {

    /** 기준 월 이하에서 가장 최근에 적용된 활성 청구 정책을 조회한다. */
    Optional<AdminTenantBillingPolicy>
            findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                    Long tenantId, LocalDate effectiveFromMonth);

    Optional<AdminTenantBillingPolicy> findByTenantIdAndEffectiveFromMonthAndDeletedAtIsNull(
            Long tenantId, LocalDate effectiveFromMonth);

    /** 정책 변경 시 기준 월보다 뒤에 예약된 활성 정책을 시간순으로 조회한다. 동일 기준 월 정책은 갱신 대상이므로 제외한다. */
    List<AdminTenantBillingPolicy>
            findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                    Long tenantId, LocalDate effectiveFromMonth);

    List<AdminTenantBillingPolicy> findAllByTenantIdInAndDeletedAtIsNull(List<Long> tenantIds);
}
