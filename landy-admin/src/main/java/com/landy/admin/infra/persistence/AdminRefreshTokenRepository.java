package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;

import javax.sql.DataSource;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 관리자 대리 로그인이 발급한 refresh 토큰을 사용자 API의 토큰 저장소 형식 그대로 기록한다.
 *
 * <p>사용자 API가 이 행으로 회전·로그아웃을 판정하므로 저장 형식이 데이터 계약이다: 토큰 원문(해시하지 않음), Seoul 기준 만료 시각,
 * DB 시각의 생성·갱신 시각, 활성 행 부분 유니크 인덱스를 충돌 키로 쓰는 upsert. 별도 이력 테이블은 없고 삭제 표시된 행이 이력이다.
 * 엔티티를 두지 않고 사용자 경로와 같은 SQL만 실행한다.
 */
@Repository
public class AdminRefreshTokenRepository {

    private final JdbcClient jdbcClient;

    public AdminRefreshTokenRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    /** 같은 토큰 값의 활성 행이 있으면 소유자와 만료 시각만 갱신해 활성 행 중복을 막는다. 호출자 트랜잭션 안에서 실행한다. */
    public void upsertActiveToken(Long userId, String tokenValue, LocalDateTime expiresAt) {
        jdbcClient
                .sql("""
                        INSERT INTO refresh_tokens (
                            user_id, token_value, expires_at, created_at, updated_at, deleted_at
                        )
                        VALUES (:userId, :tokenValue, :expiresAt, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, NULL)
                        ON CONFLICT (token_value) WHERE deleted_at IS NULL DO UPDATE SET
                            user_id = EXCLUDED.user_id,
                            expires_at = EXCLUDED.expires_at,
                            updated_at = CURRENT_TIMESTAMP
                        """)
                .param("userId", userId)
                .param("tokenValue", tokenValue)
                .param("expiresAt", expiresAt)
                .update();
    }
}
