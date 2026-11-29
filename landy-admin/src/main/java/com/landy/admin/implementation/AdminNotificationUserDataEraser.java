package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.global.config.AdminClockConfig;

/**
 * 관리자 대행 탈퇴에서 알림 데이터를 정리한다. 알림·발송 예약은 삭제 표시하고 기기 토큰은 물리 삭제한다. 은행 수집 로그는 보존 정책에
 * 따라 남긴다. 호출자 트랜잭션 안에서 실행한다.
 *
 * <p>토큰은 삭제 표시된 행까지 모두 읽어 토큰마다 silent wakeup 구독 해제 이벤트를 발행하고, 실제 DELETE는 탈퇴의 다른 정리가 모두
 * 끝난 뒤 {@link #purgeDeviceTokens(List)}로 한다. 사용자 탈퇴는 토큰을 엔티티 삭제로 지워 DELETE가 커밋 직전 flush에서 나가므로,
 * 토큰 행도 다른 컨텍스트 행보다 늦게 잠가 같은 잠금 순서를 지킨다.
 */
@Component
@RequiredArgsConstructor
public class AdminNotificationUserDataEraser {

    private final JdbcTemplate jdbcTemplate;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 알림·발송 예약을 삭제 표시하고 토큰마다 구독 해제 이벤트를 발행한 뒤, 나중에 물리 삭제할 토큰 ID를 돌려준다. */
    public List<Long> eraseForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        softDelete("notification_outbox", userId, deletedAt);
        softDelete("notifications", userId, deletedAt);
        // legacy 테이블: 후속 DROP 마이그레이션과 함께 제거한다.
        softDelete("user_overdue_reminder_settings", userId, deletedAt);
        // 구독 해제는 커밋 후 비동기로 처리한다. 플랫폼 판정과 재등록 확인은 이벤트를 받는 쪽이 한다.
        List<DeviceToken> deviceTokens = jdbcTemplate.query(
                "SELECT fcm_token_id, value, platform FROM fcm_tokens WHERE user_id = ?",
                (resultSet, rowNumber) -> new DeviceToken(
                        resultSet.getObject("fcm_token_id", Long.class),
                        resultSet.getString("value"),
                        AdminPlatform.valueOf(resultSet.getString("platform"))),
                userId);
        deviceTokens.forEach(deviceToken -> applicationEventPublisher.publishEvent(
                new AdminFcmTokenDeactivatedEvent(deviceToken.value(), deviceToken.platform())));
        return deviceTokens.stream().map(DeviceToken::fcmTokenId).toList();
    }

    /**
     * 앞서 읽은 토큰 행을 ID로 물리 삭제한다. 엔티티 삭제와 같이 한 행씩 지우며, 그 사이 다른 트랜잭션이 행을 지웠으면 탈퇴 전체를
     * 재시도 가능한 충돌로 실패시킨다.
     */
    public void purgeDeviceTokens(List<Long> fcmTokenIds) {
        for (Long fcmTokenId : fcmTokenIds) {
            int deleted = jdbcTemplate.update("DELETE FROM fcm_tokens WHERE fcm_token_id = ?", fcmTokenId);
            if (deleted != 1) {
                throw new OptimisticLockingFailureException("탈퇴 중 FCM 토큰 행이 먼저 삭제되었습니다: fcmTokenId=" + fcmTokenId);
            }
        }
    }

    /** 탈퇴 정리 대상 테이블의 활성 행에 같은 삭제 시각을 일괄 기록한다. 테이블명은 내부 호출에서 고정한다. */
    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }

    private record DeviceToken(Long fcmTokenId, String value, AdminPlatform platform) {}
}
