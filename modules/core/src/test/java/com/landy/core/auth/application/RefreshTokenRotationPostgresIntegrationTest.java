package com.landy.core.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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

import com.landy.core.auth.application.dto.JwtPayload;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleCredentialRemover;
import com.landy.core.auth.implementation.AuthUserDataLifecycle;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.AccountDeletionCoordinator;
import com.landy.core.user.implementation.UserDeletionWriter;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.implementation.UserWriter;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = RefreshTokenRotationPostgresIntegrationTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=none",
            "spring.datasource.hikari.maximum-pool-size=6"
        })
class RefreshTokenRotationPostgresIntegrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private LoginTokenIssuer loginTokenIssuer;

    @Autowired
    private JwtUtils jwtUtils;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private UserDeletionWriter userDeletionWriter;

    private Long userId;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        userRepository.deleteAll();
        userId = userRepository
                .save(UserFixture.builder()
                        .email("refresh-rotation@example.com")
                        .phone("010-1000-0101")
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();
    }

    @Test
    void concurrentSameTokenRefreshKeepsReplacementAndSiblingSessionActive() throws Exception {
        TokenPair original = loginTokenIssuer.issue(userId);
        TokenPair siblingSession = loginTokenIssuer.issue(userId);
        assertThat(original.refreshToken()).isNotEqualTo(siblingSession.refreshToken());
        assertThat(activeTokenCount()).isEqualTo(2);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<RefreshAttempt> first = executor.submit(() -> refreshAfter(start, original.refreshToken()));
            Future<RefreshAttempt> second = executor.submit(() -> refreshAfter(start, original.refreshToken()));
            start.countDown();

            List<RefreshAttempt> attempts = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(attempts).filteredOn(RefreshAttempt::succeeded).hasSize(1);
            assertThat(attempts)
                    .filteredOn(attempt -> !attempt.succeeded())
                    .extracting(RefreshAttempt::errorCode)
                    .containsExactly(ErrorCode.REFRESH_TOKEN_NOT_FOUND);
            String replacement = attempts.stream()
                    .filter(RefreshAttempt::succeeded)
                    .findFirst()
                    .orElseThrow()
                    .tokenPair()
                    .refreshToken();
            assertThat(activeTokenCount()).isEqualTo(2);
            assertThat(activeTokenCount(replacement)).isEqualTo(1);
            assertThat(activeTokenCount(siblingSession.refreshToken())).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        assertThat(deletedTokenCount(original.refreshToken())).isEqualTo(1);
    }

    @Test
    void concurrentRotationsForSameUserPreserveBothReplacementTokens() throws Exception {
        TokenPair firstSession = loginTokenIssuer.issue(userId);
        TokenPair secondSession = loginTokenIssuer.issue(userId);
        assertThat(activeTokenCount()).isEqualTo(2);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<RefreshAttempt> first = executor.submit(() -> refreshAfter(start, firstSession.refreshToken()));
            Future<RefreshAttempt> second = executor.submit(() -> refreshAfter(start, secondSession.refreshToken()));
            start.countDown();

            List<RefreshAttempt> attempts = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(attempts).allMatch(RefreshAttempt::succeeded);
            assertThat(attempts)
                    .extracting(attempt -> attempt.tokenPair().refreshToken())
                    .allSatisfy(replacement ->
                            assertThat(activeTokenCount(replacement)).isEqualTo(1));
        } finally {
            executor.shutdownNow();
        }

        assertThat(activeTokenCount()).isEqualTo(2);
        assertThat(deletedTokenCount(firstSession.refreshToken())).isEqualTo(1);
        assertThat(deletedTokenCount(secondSession.refreshToken())).isEqualTo(1);
    }

    @Test
    void validButNeverStoredRefreshTokenDoesNotRevokeExistingSessions() {
        loginTokenIssuer.issue(userId);
        String unknown = jwtUtils.getRefreshToken(JwtPayload.of(userId));

        assertThatThrownBy(() -> loginTokenIssuer.rotate(unknown, userId))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.REFRESH_TOKEN_NOT_FOUND);

        assertThat(activeTokenCount()).isEqualTo(1);
    }

    @Test
    void expiredStoredRefreshTokenIsCommittedAsDeletedBeforeRejection() {
        TokenPair expiredSession = loginTokenIssuer.issue(userId);
        TokenPair siblingSession = loginTokenIssuer.issue(userId);
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = ? WHERE token_value = ?",
                LocalDateTime.now(ZoneId.of("Asia/Seoul")).minusMinutes(1),
                expiredSession.refreshToken());

        assertThatThrownBy(() -> loginTokenIssuer.rotate(expiredSession.refreshToken(), userId))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.REFRESH_TOKEN_NOT_FOUND);

        // 반환된 실패 상태를 발급기가 예외로 바꾸기 전에 저장 작업의 독립 트랜잭션이 커밋돼야 한다.
        assertThat(deletedTokenCount(expiredSession.refreshToken())).isEqualTo(1);
        assertThat(activeTokenCount()).isEqualTo(1);
        assertThat(activeTokenCount(siblingSession.refreshToken())).isEqualTo(1);
    }

    @Test
    void concurrentIssuanceAndUnknownRefreshAreSerializedByUserLock() throws Exception {
        TokenPair existingSession = loginTokenIssuer.issue(userId);
        String unknown = jwtUtils.getRefreshToken(JwtPayload.of(userId));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            lockUser(lockHolder);

            CountDownLatch entered = new CountDownLatch(2);
            Future<TokenPair> issuance = executor.submit(() -> {
                entered.countDown();
                return loginTokenIssuer.issue(userId);
            });
            Future<RefreshAttempt> unknownRefresh = executor.submit(() -> {
                entered.countDown();
                return refreshAfter(new CountDownLatch(0), unknown);
            });

            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> issuance.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            assertThatThrownBy(() -> unknownRefresh.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            lockHolder.commit();

            TokenPair issued = issuance.get(10, TimeUnit.SECONDS);
            assertThat(unknownRefresh.get(10, TimeUnit.SECONDS).errorCode())
                    .isEqualTo(ErrorCode.REFRESH_TOKEN_NOT_FOUND);

            assertThat(activeTokenCount()).isEqualTo(2);
            assertThat(activeTokenCount(existingSession.refreshToken())).isEqualTo(1);
            assertThat(activeTokenCount(issued.refreshToken())).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentIssuanceAndWithdrawalNeverLeaveAnActiveRefreshToken() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<IssuanceAttempt> issuance = executor.submit(() -> issueAfter(start));
            Future<?> withdrawal = executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                userDeletionWriter.deleteMe(userId);
                return null;
            });
            start.countDown();

            IssuanceAttempt attempt = issuance.get(10, TimeUnit.SECONDS);
            withdrawal.get(10, TimeUnit.SECONDS);

            assertThat(activeTokenCount()).isZero();
            assertThat(userRepository.findById(userId))
                    .get()
                    .satisfies(user -> assertThat(user.isDeleted()).isTrue());
            if (attempt.succeeded()) {
                assertThat(deletedTokenCount(attempt.tokenPair().refreshToken()))
                        .isEqualTo(1);
            } else {
                assertThat(attempt.errorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private RefreshAttempt refreshAfter(CountDownLatch start, String refreshToken) throws InterruptedException {
        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            return RefreshAttempt.success(loginTokenIssuer.rotate(refreshToken, userId));
        } catch (BusinessException e) {
            return RefreshAttempt.failure(e.getErrorCode());
        }
    }

    private IssuanceAttempt issueAfter(CountDownLatch start) throws InterruptedException {
        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            return IssuanceAttempt.success(loginTokenIssuer.issue(userId));
        } catch (BusinessException e) {
            return IssuanceAttempt.failure(e.getErrorCode());
        }
    }

    private long activeTokenCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND deleted_at IS NULL", Long.class, userId);
    }

    private long activeTokenCount(String tokenValue) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE token_value = ? AND deleted_at IS NULL",
                Long.class,
                tokenValue);
    }

    private long deletedTokenCount(String tokenValue) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE token_value = ? AND deleted_at IS NOT NULL",
                Long.class,
                tokenValue);
    }

    private void lockUser(Connection connection) throws Exception {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT user_id FROM users WHERE user_id = ? FOR UPDATE")) {
            statement.setLong(1, userId);
            assertThat(statement.executeQuery().next()).isTrue();
        }
    }

    private record RefreshAttempt(TokenPair tokenPair, ErrorCode errorCode) {

        static RefreshAttempt success(TokenPair tokenPair) {
            return new RefreshAttempt(tokenPair, null);
        }

        static RefreshAttempt failure(ErrorCode errorCode) {
            return new RefreshAttempt(null, errorCode);
        }

        boolean succeeded() {
            return tokenPair != null;
        }
    }

    private record IssuanceAttempt(TokenPair tokenPair, ErrorCode errorCode) {

        static IssuanceAttempt success(TokenPair tokenPair) {
            return new IssuanceAttempt(tokenPair, null);
        }

        static IssuanceAttempt failure(ErrorCode errorCode) {
            return new IssuanceAttempt(null, errorCode);
        }

        boolean succeeded() {
            return tokenPair != null;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaAuditing
    @EnableJpaRepositories(basePackages = "com.landy")
    @EntityScan(basePackages = "com.landy")
    @Import({
        LoginTokenIssuer.class,
        JwtUtils.class,
        UserDeletionWriter.class,
        UserReader.class,
        UserWriter.class,
        AccountDeletionCoordinator.class,
        AuthUserDataLifecycle.class,
        AppleCredentialReader.class,
        AppleCredentialRemover.class,
        com.landy.core.auth.implementation.RefreshTokenStore.class,
        com.landy.core.auth.implementation.JwtTokenCodec.class
    })
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
