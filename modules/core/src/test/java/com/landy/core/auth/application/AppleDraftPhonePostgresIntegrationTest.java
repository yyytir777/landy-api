package com.landy.core.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.implementation.AppleDraftWriter;
import com.landy.core.auth.implementation.AppleEnrollmentManager;
import com.landy.core.auth.implementation.ReviewPhonePolicy;
import com.landy.core.auth.infra.apple.AppleTokenCipher;
import com.landy.core.auth.infra.apple.AppleTokenClient;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = AppleDraftPhonePostgresIntegrationTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=none",
            "spring.datasource.hikari.maximum-pool-size=6",
            "phone-verification.review-code=246810"
        })
class AppleDraftPhonePostgresIntegrationTest {

    private static final String SUBJECT = "apple-draft-subject";
    private static final String EMAIL = "apple-draft@example.com";
    private static final String PHONE_A = "010-1000-0101";
    private static final String PHONE_B = "010-1000-0102";
    private static final String REVIEW_PHONE = "010-0000-0000";

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private AppleEnrollmentManager appleEnrollmentManager;

    @Autowired
    private AppleCredentialRepository appleCredentialRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    private Long userId;

    @BeforeEach
    void setUpDraft() {
        appleCredentialRepository.deleteAll();
        userRepository.deleteAll();
        userId = userRepository
                .save(UserFixture.builder()
                        .provider(OAuthProvider.APPLE)
                        .email(EMAIL)
                        .phone(PHONE_A)
                        .userStatus(UserStatus.DRAFT)
                        .build())
                .getUserId();
        appleCredentialRepository.save(AppleCredential.create(userId, SUBJECT, "encrypted-refresh-token"));
    }

    @Test
    void resumesExistingDraftWithNewPhone() {
        User resumed = appleEnrollmentManager.prepareDraft(SUBJECT, EMAIL, PHONE_B, null);

        assertThat(resumed.getUserId()).isEqualTo(userId);
        assertThat(resumed.getPhone()).isEqualTo(PHONE_B);
        assertThat(userRepository.findById(userId)).get().satisfies(user -> {
            assertThat(user.getPhone()).isEqualTo(PHONE_B);
            assertThat(user.getUserStatus()).isEqualTo(UserStatus.DRAFT);
        });
        assertThat(appleCredentialRepository.count()).isEqualTo(1);
    }

    @Test
    void resumesDraftWithReviewPhoneWhileAnotherVerifiedAccountUsesIt() {
        userRepository.save(UserFixture.builder()
                .provider(OAuthProvider.APPLE)
                .email("previous-reviewer@example.com")
                .phone(REVIEW_PHONE)
                .userStatus(UserStatus.VERIFIED)
                .build());

        User resumed = appleEnrollmentManager.prepareDraft(SUBJECT, EMAIL, REVIEW_PHONE, null);

        assertThat(resumed.getUserId()).isEqualTo(userId);
        assertThat(userRepository.findById(userId)).get().satisfies(user -> {
            assertThat(user.getPhone()).isEqualTo(REVIEW_PHONE);
            assertThat(user.getUserStatus()).isEqualTo(UserStatus.DRAFT);
        });
    }

    @Test
    void rejectsDraftPhoneChangeWhenConcurrentConfirmationVerifiesOriginalPhone() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection confirmation = dataSource.getConnection()) {
            confirmation.setAutoCommit(false);
            int confirmationPid = lockUser(confirmation);

            Future<ResumeAttempt> resume = executor.submit(() -> {
                try {
                    return new ResumeAttempt(appleEnrollmentManager.prepareDraft(SUBJECT, EMAIL, PHONE_B, null), null);
                } catch (BusinessException exception) {
                    return new ResumeAttempt(null, exception);
                }
            });

            awaitUserStatementBlockedBy(confirmationPid);
            try (PreparedStatement statement =
                    confirmation.prepareStatement("UPDATE users SET user_status = 'VERIFIED' WHERE user_id = ?")) {
                statement.setLong(1, userId);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            confirmation.commit();

            ResumeAttempt attempt = resume.get(10, TimeUnit.SECONDS);
            User persisted = userRepository.findById(userId).orElseThrow();
            assertSoftly(softly -> {
                softly.assertThat(persisted.getPhone()).isEqualTo(PHONE_A);
                softly.assertThat(persisted.getUserStatus()).isEqualTo(UserStatus.VERIFIED);
                softly.assertThat(attempt.user()).isNull();
                softly.assertThat(attempt.failure()).isNotNull();
                if (attempt.failure() != null) {
                    softly.assertThat(attempt.failure().getErrorCode())
                            .isEqualTo(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
                }
            });
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private int lockUser(Connection connection) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT pg_backend_pid() FROM users WHERE user_id = ? FOR UPDATE")) {
            statement.setLong(1, userId);
            try (java.sql.ResultSet resultSet = statement.executeQuery()) {
                assertThat(resultSet.next()).isTrue();
                return resultSet.getInt(1);
            }
        }
    }

    private void awaitUserStatementBlockedBy(int blockerPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Boolean blocked = jdbcTemplate.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1
                        FROM pg_stat_activity
                        WHERE datname = current_database()
                          AND pid <> pg_backend_pid()
                          AND ? = ANY(pg_blocking_pids(pid))
                          AND state = 'active'
                          AND query LIKE '%users%'
                    )
                    """, Boolean.class, blockerPid);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Apple draft resume did not block on the user held by phone confirmation");
    }

    private record ResumeAttempt(User user, BusinessException failure) {}

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaAuditing
    @EnableJpaRepositories(basePackages = "com.landy")
    @EntityScan(basePackages = "com.landy")
    @Import({
        AppleEnrollmentManager.class,
        AppleDraftWriter.class,
        ReviewPhonePolicy.class,
        com.landy.core.auth.implementation.AppleCredentialReader.class,
        com.landy.core.auth.implementation.AppleTokenManager.class
    })
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }

        @Bean
        AppleTokenClient appleTokenClient() {
            return mock(AppleTokenClient.class);
        }

        @Bean
        AppleTokenCipher appleTokenCipher() {
            return mock(AppleTokenCipher.class);
        }
    }
}
