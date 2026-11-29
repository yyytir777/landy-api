package com.landy.admin.fixture;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * 사용자 경로의 가입이 남기는 모양의 users 행을 SQL로 만든다.
 *
 * <p>관리자는 사용자를 만들지 않으므로 사용자 경로 매핑 대신 저장 컬럼 그대로 넣는다. 가입처럼 role은 넣지 않아 DB 기본값(USER)을 쓰고,
 * 알림·알림톡 설정은 가입 기본값인 켜짐으로 둔다.
 */
public final class AdminUserRows {

    public static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    private AdminUserRows() {}

    /** 다른 테스트 행과 겹치지 않는 이메일로 사용자를 만들고 ID를 반환한다. */
    public static long insertUser(JdbcTemplate jdbc, String provider, String userStatus) {
        return insertUser(jdbc, UUID.randomUUID() + "@example.com", provider, userStatus, SEEDED_AT);
    }

    /** 지정한 이메일과 생성 시각으로 사용자를 만들고 ID를 반환한다. 전화번호는 비운다. */
    public static long insertUser(
            JdbcTemplate jdbc, String email, String provider, String userStatus, LocalDateTime createdAt) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO users (provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                               notify_contract_expiry, created_at, updated_at)
                            VALUES (?, ?, ?, TRUE, TRUE, TRUE, TRUE, ?, ?)
                            """, new String[] {"user_id"});
                    statement.setString(1, provider);
                    statement.setString(2, email);
                    statement.setString(3, userStatus);
                    statement.setTimestamp(4, Timestamp.valueOf(createdAt));
                    statement.setTimestamp(5, Timestamp.valueOf(createdAt));
                    return statement;
                },
                keyHolder);
        return Objects.requireNonNull(keyHolder.getKey()).longValue();
    }
}
