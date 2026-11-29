package com.landy.core.subscription.infra.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.subscription.domain.entity.SubscriptionGrant;

/** 조회마다 DB 부여를 읽어 RC 동기화나 캐시 무효화 없이 운영 혜택을 반영한다. */
public interface SubscriptionGrantRepository extends JpaRepository<SubscriptionGrant, Long> {

    List<SubscriptionGrant> findByUserIdAndDeletedAtIsNull(Long userId);
}
