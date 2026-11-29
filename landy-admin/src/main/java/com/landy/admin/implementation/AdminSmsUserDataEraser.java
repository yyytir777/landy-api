package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.config.AdminClockConfig;

/** 관리자 대행 탈퇴에서 문자 수신자 스냅샷과 발송 이력·템플릿을 같은 시각으로 삭제 표시한다. 호출자 트랜잭션 안에서 실행한다. */
@Component
@RequiredArgsConstructor
public class AdminSmsUserDataEraser {

    private final JdbcTemplate jdbcTemplate;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 수신자 스냅샷은 user_id가 없어 발송 이력을 거쳐 찾는다. */
    public void eraseForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                UPDATE sms_recipients
                SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL
                  AND sms_history_id IN (
                      SELECT sms_history_id FROM sms_histories WHERE user_id = ?
                  )
                """, deletedAt, deletedAt, userId);
        softDelete("sms_histories", userId, deletedAt);
        softDelete("sms_templates", userId, deletedAt);
    }

    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }
}
