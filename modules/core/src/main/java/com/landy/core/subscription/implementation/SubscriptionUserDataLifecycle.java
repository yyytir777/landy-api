package com.landy.core.subscription.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;

/** 사용자 행 잠금 안에서 로컬 혜택·동기화를 중단한다. 스토어 자동 갱신 해지를 대신하지 않는다. */
@Component
@Order(70)
@RequiredArgsConstructor
public class SubscriptionUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    @Override
    public String context() {
        return "subscription";
    }

    @Override
    public void deleteForUser(Long userId) {
        LocalDateTime auditTime = LocalDateTime.now(clock);
        softDelete("subscription_grants", userId, auditTime);
        jdbcTemplate.update("""
                UPDATE subscription_sync_requests
                SET state = 'STOPPED', claim_token = NULL, claimed_generation = NULL,
                    lease_until = NULL, group_operation_id = NULL, deleted_at = ?, updated_at = ?
                WHERE user_id = ? AND deleted_at IS NULL
                """, auditTime, auditTime, userId);
        softDelete("store_subscriptions", userId, auditTime);
        softDelete("subscription_sync_receipts", userId, auditTime);
        // 다른 계정의 coordinator는 건드리지 않는다. 그룹 작업은 탈퇴 source를 비활성으로 읽고 활성 대상만 처리한다.
        // 멱등 hash·대상 식별 기록은 늦은 이벤트와 복원 지원을 위해 보존한다.
        jdbcTemplate.update("""
                UPDATE revenuecat_webhook_events SET raw_payload = NULL, updated_at = ?
                WHERE CONCAT(',', target_user_ids, ',') LIKE ?
                """, auditTime, "%," + userId + ",%");
    }

    private void softDelete(String table, Long userId, LocalDateTime auditTime) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ? WHERE user_id = ? AND deleted_at IS NULL",
                auditTime,
                auditTime,
                userId);
    }
}
