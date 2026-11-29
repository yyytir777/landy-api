package com.landy.core.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleEnrollmentManager;
import com.landy.core.auth.implementation.AuthDeviceSessionCleaner;
import com.landy.core.auth.implementation.JwtTokenCodec;
import com.landy.core.auth.implementation.LoginAccountPreparer;
import com.landy.core.auth.implementation.LoginResponseIssuer;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.implementation.OAuthAuthenticator;
import com.landy.core.auth.implementation.PhoneVerificationCodeWriter;
import com.landy.core.auth.implementation.PhoneVerificationDraftPreparer;
import com.landy.core.auth.implementation.PhoneVerifiedUserWriter;
import com.landy.core.auth.implementation.RefreshTokenStore;
import com.landy.core.auth.implementation.ReviewPhonePolicy;
import com.landy.core.auth.implementation.VerificationSmsGateway;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.UserFixture;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.property.implementation.PropertyAppender;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.auth.application.dto.AuthResult;
import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = PhoneVerificationPostgresIntegrationTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=none",
            "spring.datasource.hikari.maximum-pool-size=6",
            "phone-verification.review-code=246810"
        })
class PhoneVerificationPostgresIntegrationTest {

    private static final String EMAIL = "phone-verification@example.com";
    private static final String PHONE_A = "010-1000-0101";
    private static final String PHONE_B = "010-2000-0202";
    private static final String REVIEW_PHONE = "010-0000-0000";
    private static final String REVIEW_CODE = "246810";

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private AuthService authService;

    @Autowired
    private com.landy.core.auth.implementation.PhoneVerificationManager verification;

    @Autowired
    private LoginResponseIssuer responses;

    @MockitoBean
    private OAuthAuthenticator authenticator;

    @MockitoBean
    private AppleEnrollmentManager appleEnrollment;

    @MockitoBean
    private AppleCredentialReader appleCredentials;

    @MockitoBean
    private RefreshTokenStore refreshTokenStore;

    @MockitoBean
    private JwtTokenCodec jwtTokenCodec;

    @MockitoBean
    private AuthDeviceSessionCleaner deviceSessionCleaner;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @MockitoBean
    private VerificationSmsGateway smsGateway;

    @MockitoBean
    private LoginTokenIssuer loginTokenIssuer;

    @MockitoBean
    private PropertyAppender propertyAppender;

    private final Queue<SentCode> sentCodes = new ConcurrentLinkedQueue<>();
    private Long userId;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM phone_verifications");
        userRepository.deleteAll();
        sentCodes.clear();
        userId = userRepository
                .save(UserFixture.builder().email(EMAIL).phone(PHONE_A).build())
                .getUserId();
        when(authenticator.authenticate(argThat((PhoneVerificationCommand command) ->
                        command != null && command.provider() == ExternalOAuthProvider.KAKAO)))
                .thenAnswer(invocation -> {
                    PhoneVerificationCommand command = invocation.getArgument(0);
                    String token = command.token();
                    String verifiedPhone = token.startsWith("verified:") ? token.substring("verified:".length()) : null;
                    return new OAuthUserInfo(EMAIL, verifiedPhone);
                });
        when(authenticator.authenticate(argThat((LoginCommand command) ->
                        command != null && command.provider() == ExternalOAuthProvider.KAKAO)))
                .thenAnswer(invocation -> {
                    LoginCommand command = invocation.getArgument(0);
                    String token = command.token();
                    String verifiedPhone = token.startsWith("verified:") ? token.substring("verified:".length()) : null;
                    return new OAuthUserInfo(EMAIL, verifiedPhone);
                });
        when(loginTokenIssuer.issueAccessToken(anyLong())).thenReturn("access-token");
        when(loginTokenIssuer.issue(anyLong())).thenReturn(new TokenPair("access-token", "refresh-token"));
        doAnswer(invocation -> {
                    sentCodes.add(new SentCode(invocation.getArgument(0), invocation.getArgument(1)));
                    return null;
                })
                .when(smsGateway)
                .sendVerificationCode(anyString(), anyString());
    }

    @Test
    void failedSmsAfterPhoneChangeCannotVerifyNewPhoneWithOldCode() {
        send(PHONE_A);
        String oldCode = lastSentCode(PHONE_A);
        doAnswer(invocation -> {
                    throw new IllegalStateException("SMS unavailable");
                })
                .when(smsGateway)
                .sendVerificationCode(eq(PHONE_B), anyString());

        assertThatThrownBy(() -> send(PHONE_B)).isInstanceOf(IllegalStateException.class);

        assertInvalidCode(oldCode);
        assertUser(PHONE_B, UserStatus.DRAFT);
    }

    @Test
    void oldCodeCannotConfirmWhileSmsForChangedPhoneIsInFlight() throws Exception {
        send(PHONE_A);
        String oldCode = lastSentCode(PHONE_A);
        CountDownLatch smsEntered = new CountDownLatch(1);
        CountDownLatch releaseSms = new CountDownLatch(1);
        blockSms(PHONE_B, smsEntered, releaseSms);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<LoginResponse> sending = executor.submit(() -> send(PHONE_B));
            assertThat(smsEntered.await(5, TimeUnit.SECONDS)).isTrue();

            assertInvalidCode(oldCode);
            assertUser(PHONE_B, UserStatus.DRAFT);

            releaseSms.countDown();
            assertThat(sending.get(10, TimeUnit.SECONDS).result()).isEqualTo(AuthResult.PHONE_VERIFY_REQUIRED);
            assertThat(confirm(lastSentCode(PHONE_B)).result()).isEqualTo(AuthResult.SUCCESS);
            assertUser(PHONE_B, UserStatus.VERIFIED);
        } finally {
            releaseSms.countDown();
            shutdown(executor);
        }
    }

    @Test
    void legacyCodeWithoutDestinationPhoneCannotVerifyCurrentPhone() {
        jdbcTemplate.update(
                """
                INSERT INTO phone_verifications (
                    user_id, code, expires_at, attempts, created_at, updated_at
                ) VALUES (?, '123456', ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, userId, LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusMinutes(3));

        assertInvalidCode("123456");
        assertUser(PHONE_A, UserStatus.DRAFT);
    }

    @ParameterizedTest(name = "existing active code: {0}")
    @ValueSource(booleans = {false, true})
    void concurrentSuccessfulSendsSerializeOnUserAndLeaveOneActiveCode(boolean existingCode) throws Exception {
        if (existingCode) {
            send(PHONE_A);
        }
        User preparedDraft = userRepository.findById(userId).orElseThrow();
        CountDownLatch smsEntered = new CountDownLatch(2);
        CountDownLatch releaseSms = new CountDownLatch(1);
        blockSms(PHONE_A, smsEntered, releaseSms);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            lockUser(lockHolder);
            Future<LoginResponse> first = executor.submit(() -> sendPreparedDraft(preparedDraft));
            Future<LoginResponse> second = executor.submit(() -> sendPreparedDraft(preparedDraft));
            assertThat(smsEntered.await(5, TimeUnit.SECONDS)).isTrue();
            releaseSms.countDown();

            // Both requests must wait on the user even when no verification row exists yet.
            assertThatThrownBy(() -> first.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            assertThatThrownBy(() -> second.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            awaitBlockedUserQueries(2);
            lockHolder.commit();

            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .extracting(LoginResponse::result)
                    .containsExactly(AuthResult.PHONE_VERIFY_REQUIRED, AuthResult.PHONE_VERIFY_REQUIRED);
            assertThat(activeCodeCount()).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM phone_verifications WHERE user_id = ? AND deleted_at IS NOT NULL",
                            Long.class,
                            userId))
                    .isEqualTo(existingCode ? 2 : 1);
            assertThat(sentCodes).extracting(SentCode::code).contains(activeCode());
            assertThat(confirm(activeCode()).result()).isEqualTo(AuthResult.SUCCESS);
            assertUser(PHONE_A, UserStatus.VERIFIED);
        } finally {
            releaseSms.countDown();
            shutdown(executor);
        }
    }

    @Test
    void delayedSmsForPreviousPhoneCannotReplaceCurrentPhonesCode() throws Exception {
        User staleDraft = userRepository.findById(userId).orElseThrow();
        CountDownLatch smsEntered = new CountDownLatch(1);
        CountDownLatch releaseSms = new CountDownLatch(1);
        blockSms(PHONE_A, smsEntered, releaseSms);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<LoginResponse> staleSend = executor.submit(() -> sendPreparedDraft(staleDraft));
            assertThat(smsEntered.await(5, TimeUnit.SECONDS)).isTrue();
            send(PHONE_B);
            String currentCode = lastSentCode(PHONE_B);
            Long currentId = activeCodeId();

            releaseSms.countDown();

            assertStaleSendRejected(staleSend);
            assertThat(activeCodeCount()).isEqualTo(1);
            assertThat(activeCodeId()).isEqualTo(currentId);
            assertThat(confirm(currentCode).result()).isEqualTo(AuthResult.SUCCESS);
            assertUser(PHONE_B, UserStatus.VERIFIED);
        } finally {
            releaseSms.countDown();
            shutdown(executor);
        }
    }

    @Test
    void delayedSmsCannotCreateCodeAfterUserWasVerified() throws Exception {
        send(PHONE_A);
        String currentCode = lastSentCode(PHONE_A);
        User staleDraft = userRepository.findById(userId).orElseThrow();
        CountDownLatch smsEntered = new CountDownLatch(1);
        CountDownLatch releaseSms = new CountDownLatch(1);
        blockSms(PHONE_A, smsEntered, releaseSms);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<LoginResponse> staleSend = executor.submit(() -> sendPreparedDraft(staleDraft));
            assertThat(smsEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(confirm(currentCode).result()).isEqualTo(AuthResult.SUCCESS);

            releaseSms.countDown();

            assertStaleSendRejected(staleSend);
            assertThat(activeCodeCount()).isZero();
            assertUser(PHONE_A, UserStatus.VERIFIED);
        } finally {
            releaseSms.countDown();
            shutdown(executor);
        }
    }

    @Test
    void draftPreparationCannotChangePhoneAfterConcurrentVerification() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            lockUser(lockHolder);
            Future<LoginResponse> sending = executor.submit(() -> send(PHONE_B));
            awaitBlockedUserQueries(1);
            try (PreparedStatement statement =
                    lockHolder.prepareStatement("UPDATE users SET user_status = 'VERIFIED' WHERE user_id = ?")) {
                statement.setLong(1, userId);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            lockHolder.commit();

            assertStaleSendRejected(sending);
            assertUser(PHONE_A, UserStatus.VERIFIED);
            assertThat(activeCodeCount()).isZero();
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void trustedPhoneLoginCannotVerifyPhoneChangedByConcurrentDraftUpdate() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            lockUser(lockHolder);
            Future<LoginResponse> login = executor.submit(() -> loginWithVerifiedPhone(PHONE_A));
            awaitBlockedUserQueries(1);
            try (PreparedStatement statement =
                    lockHolder.prepareStatement("UPDATE users SET phone = ? WHERE user_id = ?")) {
                statement.setString(1, PHONE_B);
                statement.setLong(2, userId);
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            lockHolder.commit();

            assertThat(login.get(10, TimeUnit.SECONDS).result()).isEqualTo(AuthResult.SUCCESS);
            assertUser(PHONE_A, UserStatus.VERIFIED);
        } finally {
            shutdown(executor);
        }
    }

    @Test
    void reviewPhoneVerifiesWithFixedCodeWhileAnotherVerifiedAccountUsesIt() {
        userRepository.save(UserFixture.builder()
                .email("previous-reviewer@example.com")
                .phone(REVIEW_PHONE)
                .userStatus(UserStatus.VERIFIED)
                .build());

        send(REVIEW_PHONE);

        assertThat(sentCodes).isEmpty();
        assertThat(confirm(REVIEW_CODE).result()).isEqualTo(AuthResult.SUCCESS);
        assertUser(REVIEW_PHONE, UserStatus.VERIFIED);
        assertThat(countActiveVerifiedUsers(REVIEW_PHONE)).isEqualTo(2);
    }

    @Test
    void confirmedIdentityRollsBackWhenSessionIssuanceFails() {
        send(PHONE_A);
        String code = lastSentCode(PHONE_A);
        IllegalStateException failure = new IllegalStateException("refresh token storage failed");
        when(loginTokenIssuer.issue(userId)).thenThrow(failure);

        assertThatThrownBy(
                        () -> authService.confirmPhoneVerification(userId, new ConfirmPhoneVerificationCommand(code)))
                .isSameAs(failure);

        assertUser(PHONE_A, UserStatus.DRAFT);
        assertThat(activeCodeCount()).isEqualTo(1);
        assertThat(activeCode()).isEqualTo(code);
    }

    @Test
    void phoneOutsideReviewBlockStillAllowsOnlyOneVerifiedAccount() {
        userRepository.saveAndFlush(UserFixture.builder()
                .email("verified-owner@example.com")
                .phone(PHONE_B)
                .userStatus(UserStatus.VERIFIED)
                .build());

        assertThatThrownBy(() -> userRepository.saveAndFlush(UserFixture.builder()
                        .email("another-owner@example.com")
                        .phone(PHONE_B)
                        .userStatus(UserStatus.VERIFIED)
                        .build()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private LoginResponse send(String phone) {
        return authService.sendPhoneVerification(
                new PhoneVerificationCommand(ExternalOAuthProvider.KAKAO, "oauth-token", phone, null));
    }

    /** 이미 읽힌 DRAFT를 전달하는 race는 실제 발송·코드 기록 단계에서 검증한다. */
    private LoginResponse sendPreparedDraft(User draft) {
        verification.requireDraft(draft);
        verification.sendVerificationCode(draft);
        return responses.verificationRequired(draft);
    }

    private LoginResponse loginWithVerifiedPhone(String phone) {
        return authService.login(new LoginCommand(ExternalOAuthProvider.KAKAO, "verified:" + phone));
    }

    private LoginResponse confirm(String code) {
        return authService.confirmPhoneVerification(userId, new ConfirmPhoneVerificationCommand(code));
    }

    private void assertInvalidCode(String code) {
        assertThatThrownBy(() -> confirm(code))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.PHONE_VERIFICATION_INVALID);
    }

    private void assertStaleSendRejected(Future<LoginResponse> sending) {
        assertThatThrownBy(() -> sending.get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    private void assertUser(String phone, UserStatus status) {
        assertThat(userRepository.findById(userId)).get().satisfies(user -> {
            assertThat(user.getPhone()).isEqualTo(phone);
            assertThat(user.getUserStatus()).isEqualTo(status);
        });
    }

    private String lastSentCode(String phone) {
        return sentCodes.stream()
                .filter(sent -> sent.phone().equals(phone))
                .reduce((first, second) -> second)
                .orElseThrow()
                .code();
    }

    private void blockSms(String phone, CountDownLatch entered, CountDownLatch release) {
        doAnswer(invocation -> {
                    sentCodes.add(new SentCode(invocation.getArgument(0), invocation.getArgument(1)));
                    entered.countDown();
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    return null;
                })
                .when(smsGateway)
                .sendVerificationCode(eq(phone), anyString());
    }

    private long activeCodeCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM phone_verifications WHERE user_id = ? AND deleted_at IS NULL",
                Long.class,
                userId);
    }

    private Long activeCodeId() {
        return jdbcTemplate.queryForObject(
                "SELECT phone_verification_id FROM phone_verifications WHERE user_id = ? AND deleted_at IS NULL",
                Long.class,
                userId);
    }

    private String activeCode() {
        return jdbcTemplate.queryForObject(
                "SELECT code FROM phone_verifications WHERE user_id = ? AND deleted_at IS NULL", String.class, userId);
    }

    private void lockUser(Connection connection) throws Exception {
        try (PreparedStatement statement =
                connection.prepareStatement("SELECT user_id FROM users WHERE user_id = ? FOR UPDATE")) {
            statement.setLong(1, userId);
            assertThat(statement.executeQuery().next()).isTrue();
        }
    }

    private void awaitBlockedUserQueries(int expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        long blocked;
        do {
            blocked = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database()
                      AND pid <> pg_backend_pid()
                      AND wait_event_type = 'Lock'
                      AND cardinality(pg_blocking_pids(pid)) > 0
                      AND query LIKE '%users%'
                    """, Long.class);
            if (blocked >= expected) {
                return;
            }
            Thread.yield();
        } while (System.nanoTime() < deadline);
        assertThat(blocked)
                .as("queries blocked while accessing the locked user row")
                .isGreaterThanOrEqualTo(expected);
    }

    private void shutdown(ExecutorService executor) throws InterruptedException {
        executor.shutdownNow();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }

    private int countActiveVerifiedUsers(String phone) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE phone = ? AND user_status <> 'DRAFT' AND deleted_at IS NULL",
                Integer.class,
                phone);
    }

    private record SentCode(String phone, String code) {}

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaAuditing
    @EnableJpaRepositories(basePackages = "com.landy")
    @EntityScan(basePackages = "com.landy")
    @Import({
        com.landy.core.auth.implementation.PhoneVerificationManager.class,
        AuthService.class,
        LoginAccountPreparer.class,
        PhoneVerificationDraftPreparer.class,
        UserReader.class,
        com.landy.core.auth.implementation.LoginResponseIssuer.class,
        PhoneVerificationCodeWriter.class,
        PhoneVerifiedUserWriter.class,
        ReviewPhonePolicy.class,
        ConstraintViolationClassifier.class
    })
    static class TestApplication {

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
