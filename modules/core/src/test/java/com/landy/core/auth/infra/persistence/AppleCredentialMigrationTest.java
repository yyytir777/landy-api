package com.landy.core.auth.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class AppleCredentialMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;

    @BeforeAll
    static void migrate() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbcClient = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    @DisplayName("users provider 제약은 APPLE을 허용하고 기존 provider 행을 유지한다")
    void usersProviderConstraintAllowsAppleAndKeepsExistingProviders() {
        insertUser("KAKAO", "kakao@example.com");
        insertUser("GOOGLE", "google@example.com");
        insertUser("APPLE", "apple@example.com");

        assertThat(countProviderConstraintUsers()).isEqualTo(3);
        assertThatThrownBy(() -> insertUser("UNKNOWN", "unknown@example.com"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("활성 Apple credential은 subject와 userId가 각각 유일하다")
    void activeCredentialRequiresUniqueSubjectAndUserId() {
        long firstUserId = insertUser("APPLE", "first@example.com");
        long secondUserId = insertUser("APPLE", "second@example.com");
        insertCredential(firstUserId, "subject-1");

        assertThatThrownBy(() -> insertCredential(secondUserId, "subject-1"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertCredential(firstUserId, "subject-2"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("Apple credential을 물리 삭제하면 같은 subject로 다시 가입할 수 있다")
    void physicalDeleteAllowsSubjectReuse() {
        long firstUserId = insertUser("APPLE", "deleted@example.com");
        long secondUserId = insertUser("APPLE", "rejoined@example.com");
        insertCredential(firstUserId, "rejoin-subject");

        jdbcClient
                .sql("delete from apple_credentials where user_id = :userId")
                .param("userId", firstUserId)
                .update();

        insertCredential(secondUserId, "rejoin-subject");
        assertThat(countCredentialsBySubject("rejoin-subject")).isOne();
    }

    private long insertUser(String provider, String email) {
        return jdbcClient
                .sql("""
                    insert into users (
                        phone, provider, email, user_status,
                        notify_due, notify_overdue, notify_contract_expiry, role,
                        created_at, updated_at
                    ) values (
                        null, :provider, :email, 'DRAFT',
                        true, true, true, 'USER', now(), now()
                    ) returning user_id
                    """)
                .param("provider", provider)
                .param("email", email)
                .query(Long.class)
                .single();
    }

    private void insertCredential(long userId, String subject) {
        jdbcClient.sql("""
                    insert into apple_credentials (
                        user_id, subject, encrypted_refresh_token, created_at, updated_at
                    ) values (:userId, :subject, 'encrypted', now(), now())
                    """).param("userId", userId).param("subject", subject).update();
    }

    private int countProviderConstraintUsers() {
        return jdbcClient.sql("""
                    select count(*)
                    from users
                    where email in ('kakao@example.com', 'google@example.com', 'apple@example.com')
                    """).query(Integer.class).single();
    }

    private int countCredentialsBySubject(String subject) {
        return jdbcClient
                .sql("select count(*) from apple_credentials where subject = :subject")
                .param("subject", subject)
                .query(Integer.class)
                .single();
    }
}
