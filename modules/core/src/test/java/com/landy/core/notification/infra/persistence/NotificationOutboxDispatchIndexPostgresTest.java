package com.landy.core.notification.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** 발송 claim 조회가 V46의 부분 인덱스만으로 처리되는지 실제 PostgreSQL 스키마에서 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class NotificationOutboxDispatchIndexPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;

    @BeforeAll
    static void migrateSchema() {
        // V46은 CREATE INDEX CONCURRENTLY를 쓰는 비트랜잭션 migration이라 fixture 설정으로 실행한다.
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbcClient = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void servesDispatchClaimFromTheIndexWithoutSortingAccumulatedHistory() {
        jdbcClient.sql("DELETE FROM notification_outbox").update();
        // 누적 이력(SENT) 대비 발송 대상이 소수인 정상 운영 분포를 만든다.
        jdbcClient.sql("""
                    INSERT INTO notification_outbox (
                        notification_id, user_id, fcm_token_id, token_value, status, attempts,
                        last_attempted_at, created_at, updated_at)
                    SELECT i, 1, 1, 'token', CASE WHEN i % 100 = 0 THEN 'FAILED' ELSE 'SENT' END, 1,
                           now() - interval '1 day', now() - (i * interval '1 second'), now()
                    FROM generate_series(1, 20000) AS i
                    """).update();
        jdbcClient.sql("ANALYZE notification_outbox").update();

        // findAllReadyToDispatch가 만드는 SQL과 같은 형태다. 상태 목록은 리터럴이어야 부분 인덱스가 증명된다.
        String plan = String.join("\n", jdbcClient.sql("""
                    EXPLAIN SELECT notification_outbox_event_id FROM notification_outbox
                    WHERE deleted_at is null
                      AND status in ('PENDING','SENDING','FAILED')
                      AND attempts < 7
                      AND (last_attempted_at is null or last_attempted_at <= now())
                    ORDER BY created_at
                    FETCH FIRST 100 ROWS ONLY
                    """).query(String.class).list());

        assertThat(plan).contains("ix_notification_outbox_dispatch_ready");
        // 정렬 노드가 생기면 claim마다 발송 대상 전체를 정렬한다.
        assertThat(plan).doesNotContain("Sort");
        assertThat(plan).doesNotContain("Seq Scan");
    }
}
