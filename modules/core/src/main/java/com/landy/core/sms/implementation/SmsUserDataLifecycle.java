package com.landy.core.sms.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;

@Component
@Order(50)
@RequiredArgsConstructor
public class SmsUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    /**
     * 탈퇴 조립 단계에서 문자 데이터 정리 기여자를 구분하는 고유 이름을 반환한다.
     */
    @Override
    public String context() {
        return "sms";
    }

    /**
     * 탈퇴 트랜잭션에서 문자 수신자 스냅샷과 이력·템플릿을 같은 시각으로 비활성화한다.
     */
    @Override
    public void deleteForUser(Long userId) {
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

    /**
     * 지정한 문자 테이블의 활성 사용자 행에 삭제 시각을 반영한다.
     */
    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }
}
