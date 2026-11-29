package com.landy.admin.infra.persistence;

import java.util.List;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminStoreSubscription;

public interface AdminStoreSubscriptionRepository extends Repository<AdminStoreSubscription, Long> {

    List<AdminStoreSubscription> findAllByUserIdOrderByStoreSubscriptionIdDesc(Long userId);
}
