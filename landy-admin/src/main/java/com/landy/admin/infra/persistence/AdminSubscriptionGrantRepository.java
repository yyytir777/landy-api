package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminSubscriptionGrant;

/** 사용자 행 잠금 뒤 쓰며 멱등 조회는 회수·삭제 여부와 관계없이 최초 발급 행을 읽는다. */
public interface AdminSubscriptionGrantRepository extends Repository<AdminSubscriptionGrant, Long> {

    List<AdminSubscriptionGrant> findAllByUserIdOrderBySubscriptionGrantIdDesc(Long userId);

    Optional<AdminSubscriptionGrant> findByUserIdAndRequestKey(Long userId, String requestKey);

    Optional<AdminSubscriptionGrant> findByUserIdAndSubscriptionGrantIdAndDeletedAtIsNull(Long userId, Long grantId);

    AdminSubscriptionGrant save(AdminSubscriptionGrant grant);
}
