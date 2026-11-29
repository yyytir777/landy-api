package com.landy.core.notification.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.notification.implementation.device.FcmTokenManager;

@Component
@Order(30)
@RequiredArgsConstructor
public class NotificationUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final FcmTokenManager fcmTokenManager;
    private final Clock clock;

    /** 탈퇴 정리 참여자를 알림 도메인으로 식별하여 도메인별 처리 결과를 구분하게 한다. */
    @Override
    public String context() {
        return "notification";
    }

    /** 탈퇴 사용자의 알림·발송 예약은 soft delete하고 기기 토큰은 삭제한다. */
    @Override
    public void deleteForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        softDelete("notification_outbox", userId, deletedAt);
        softDelete("notifications", userId, deletedAt);
        // legacy 테이블: 후속 DROP 마이그레이션과 함께 제거한다.
        softDelete("user_overdue_reminder_settings", userId, deletedAt);
        // push token은 물리 삭제하고, 기존 domain event 경로로 topic 구독 해제를 예약한다.
        fcmTokenManager.deleteAllFcmTokens(userId);
    }

    /** 탈퇴 정리 대상 테이블의 활성 행에 동일한 삭제 시각을 일괄 기록해 엔티티를 전부 로딩하지 않고 정리한다. */
    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }
}
