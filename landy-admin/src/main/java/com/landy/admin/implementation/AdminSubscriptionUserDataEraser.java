package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.config.AdminClockConfig;

/**
 * 관리자 대행 탈퇴에서 구독 접근권과 자기 동기화 claim을 중단한다. 호출자가 users 행을 먼저 잠근 트랜잭션에 참여한다.
 * 다른 계정의 coordinator는 수정하지 않아 소유권 작업의 user 오름차순 잠금과 역전시키지 않는다.
 * 최소 UUID·멱등 이벤트·소유권 연결은 스토어 명시 복원의 근거로 보존한다.
 */
@Component
@RequiredArgsConstructor
public class AdminSubscriptionUserDataEraser {

    private final JdbcTemplate jdbcTemplate;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseForUser(Long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                UPDATE subscription_grants SET deleted_at = ?, updated_at = ?
                WHERE user_id = ? AND deleted_at IS NULL
                """, now, now, userId);
        jdbcTemplate.update("""
                UPDATE subscription_sync_requests SET state = 'STOPPED', claim_token = NULL,
                    claimed_generation = NULL, lease_until = NULL, group_operation_id = NULL,
                    deleted_at = ?, updated_at = ? WHERE user_id = ? AND deleted_at IS NULL
                """, now, now, userId);
        jdbcTemplate.update("""
                UPDATE store_subscriptions SET deleted_at = ?, updated_at = ?
                WHERE user_id = ? AND deleted_at IS NULL
                """, now, now, userId);
        jdbcTemplate.update("""
                UPDATE subscription_sync_receipts SET deleted_at = ?, updated_at = ?
                WHERE user_id = ? AND deleted_at IS NULL
                """, now, now, userId);
        // CSV는 정렬한 Long ID만 담는다. 1과 11을 혼동하지 않도록 양쪽 구분자를 포함해서 찾는다.
        jdbcTemplate.update("""
                UPDATE revenuecat_webhook_events SET raw_payload = NULL, updated_at = ?
                WHERE CONCAT(',', target_user_ids, ',') LIKE ?
                """, now, "%," + userId + ",%");
    }
}
