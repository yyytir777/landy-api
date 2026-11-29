package com.landy.core.subscription.infra.persistence;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.subscription.domain.entity.SubscriptionSyncReceipt;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public interface SubscriptionSyncReceiptRepository extends JpaRepository<SubscriptionSyncReceipt, Long> {

    Optional<SubscriptionSyncReceipt> findByUserIdAndEnvironmentAndRequestKey(
            Long userId, SubscriptionEnvironment environment, String requestKey);

    /** 짧은 시간에 새로 제시된 요청 키 수다. 반복 결제 증거를 가장한 원천 조회를 묶는 데 쓴다. */
    long countByUserIdAndEnvironmentAndCreatedAtAfter(
            Long userId, SubscriptionEnvironment environment, LocalDateTime createdAfter);
}
