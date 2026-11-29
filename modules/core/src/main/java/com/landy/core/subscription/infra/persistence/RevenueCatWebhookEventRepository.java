package com.landy.core.subscription.infra.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.subscription.domain.entity.RevenueCatWebhookEvent;

public interface RevenueCatWebhookEventRepository extends JpaRepository<RevenueCatWebhookEvent, Long> {

    Optional<RevenueCatWebhookEvent> findByProjectIdAndEventId(String projectId, String eventId);
}
