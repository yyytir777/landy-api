package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminAppReleasePolicy;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;

/** 앱 배포 정책 목록과 수정 대상의 관리자 조회다. 수정은 호출 트랜잭션의 변경 감지로 반영하고 행을 만들거나 지우지 않는다. */
public interface AdminAppReleasePolicyRepository extends Repository<AdminAppReleasePolicy, Long> {

    Page<AdminAppReleasePolicy> findAllByDeletedAtIsNull(Pageable pageable);

    @Query("""
            select p from AdminAppReleasePolicy p
            where p.deletedAt is null
              and (:platform is null or p.platform = :platform)
              and (:channel is null or p.channel = :channel)
            """)
    Page<AdminAppReleasePolicy> findAllByAdminFilter(
            @Param("platform") AdminAppPlatform platform, @Param("channel") AdminAppChannel channel, Pageable pageable);

    Optional<AdminAppReleasePolicy> findByAppReleasePolicyIdAndDeletedAtIsNull(Long appReleasePolicyId);
}
