package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.AdminUserService;
import com.landy.admin.application.dto.AdminImpersonationTokenResponse;
import com.landy.admin.application.dto.AdminUpdateAlimtalkEnabledCommand;
import com.landy.admin.application.dto.AdminUpdateNotifySettingsCommand;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.infra.apple.AdminAppleTokenRevoker;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.contractocr.domain.event.ContractOcrStorageReadyEvent;
import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.domain.entity.PhoneVerification;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.auth.implementation.JwtTokenCodec;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.infra.apple.AppleTokenCipher;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.auth.infra.persistence.PhoneVerificationRepository;
import com.landy.core.auth.infra.persistence.RefreshTokenRepository;
import com.landy.core.fixture.ContractDocumentStateFixture;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.event.FcmTokenDeactivatedEvent;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.event.ContractStorageReadyEvent;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStoredDocumentRepository;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.domain.entity.RoomMemo;
import com.landy.core.rental.room.infra.persistence.RoomMemoRepository;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.sms.domain.entity.SmsHistory;
import com.landy.core.sms.domain.entity.SmsRecipient;
import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.infra.persistence.SmsHistoryRepository;
import com.landy.core.sms.infra.persistence.SmsRecipientRepository;
import com.landy.core.sms.infra.persistence.SmsTemplateRepository;
import com.landy.core.translation.domain.entity.TranslationProviderCall;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.UserDeletionWriter;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.subscription.application.SubscriptionUseCase;

/**
 * 관리자가 사용자 행에 쓴 결과를 사용자 경로가 그대로 받아들이는지 실제 PostgreSQL에서 대조한다. 로직은 공유하지 않으므로 규칙이 한쪽만
 * 바뀌면 이 데이터 계약 검증이 먼저 알린다.
 *
 * <p>대행 탈퇴는 사용자 경로가 만든 데이터에 실행한 DB 전체 결과가 사용자 경로 탈퇴(core {@code UserDeletionWriter})의 결과와 같아야
 * 한다. 대리 로그인 refresh 토큰은 사용자 API가 회전할 수 있어야 하고, 알림 설정은 사용자 경로가 같은 값으로 읽어야 한다.
 *
 * <p>같은 시드에서 두 탈퇴를 각각 롤백하는 트랜잭션 안에서 실행하고, 그 안에서 모든 테이블의 행을 읽어 비교한다. 시드와 같은 값은
 * 그대로, 바뀐 시각은 Asia/Seoul·UTC 현재 시각 중 어느 기준인지로 바꿔 비교하므로 두 실행의 시각 차이는 무시하고 시간대 의미는
 * 대조한다. 새로 생긴 행은 식별자를 빼고 비교한다. 커밋 뒤 비동기 처리가 끼지 않도록 시드의 실행·만료 시각은 먼 미래로 둔다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminCoreContractApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(FirebaseTestConfiguration.class)
@RecordApplicationEvents
class AdminUserCoreContractPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final long ADMIN_ID = 0L;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime FAR_FUTURE = LocalDateTime.of(2099, 1, 1, 0, 0);
    private static final String APPLE_TOKEN_ENCRYPTION_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    @Autowired
    private AdminUserService adminUserService;

    @Autowired
    private UserDeletionWriter userDeletionWriter;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents applicationEvents;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminSubscriptionGrantWriter adminSubscriptionGrantWriter;

    @Autowired
    private AdminSubscriptionReader adminSubscriptionReader;

    @Autowired
    private SubscriptionUseCase subscriptionUseCase;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PhoneVerificationRepository phoneVerificationRepository;

    @Autowired
    private AppleCredentialRepository appleCredentialRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private RoomMemoRepository roomMemoRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantBillingPolicyRepository tenantBillingPolicyRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationOutboxEventRepository notificationOutboxEventRepository;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @Autowired
    private SmsTemplateRepository smsTemplateRepository;

    @Autowired
    private SmsHistoryRepository smsHistoryRepository;

    @Autowired
    private SmsRecipientRepository smsRecipientRepository;

    @Autowired
    private ContractJobRepository contractJobRepository;

    @Autowired
    private ContractDocumentRepository contractDocumentRepository;

    @Autowired
    private ContractStoredDocumentRepository storedDocumentRepository;

    @Autowired
    private ContractDocumentKeyFactory keyFactory;

    @Autowired
    private LoginTokenIssuer loginTokenIssuer;

    @Autowired
    private JwtTokenCodec jwtTokenCodec;

    @MockitoBean
    private AdminAppleTokenRevoker appleTokenRevoker;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Test
    void adminDeletionLeavesTheSameDatabaseAsUserDeletion() {
        long userId = seed(OAuthProvider.KAKAO);
        // 다른 사용자의 행이 그대로인지도 DB 전체 비교에 함께 들어간다.
        seed(OAuthProvider.GOOGLE);

        RunResult core = runAndRollback(id -> userDeletionWriter.deleteMe(id), userId);
        RunResult admin = runAndRollback(id -> adminUserService.deleteUser(ADMIN_ID, id), userId);

        assertThat(core.changedTables())
                .contains(
                        "users",
                        "fcm_tokens",
                        "contract_storage_outbox",
                        "tenants",
                        "management_contacts",
                        "management_contact_properties",
                        "usage_allowances",
                        "usage_reservations");
        assertThat(admin.database()).isEqualTo(core.database());
        // 제출 전 알림톡과 검수 전 문서는 반환, 제출된 알림톡은 소비로 종결해 예약이 영구히 묶이지 않는다.
        assertThat(core.database().get("usage_reservations").kept().values().stream()
                        .filter(row -> ((Number) row.get("user_id")).longValue() == userId)
                        .toList())
                .extracting(row -> row.get("feature") + ":" + row.get("status"))
                .containsExactlyInAnyOrder("ALIMTALK:RELEASED", "ALIMTALK:CONSUMED", "CONTRACT_REGISTRATION:RELEASED");
        assertThat(core.database().get("usage_allowances").kept().values().stream()
                        .filter(row -> ((Number) row.get("user_id")).longValue() == userId)
                        .toList())
                .singleElement()
                .satisfies(row -> {
                    assertThat(((Number) row.get("alimtalk_remaining")).intValue())
                            .isEqualTo(29);
                    assertThat(((Number) row.get("alimtalk_reserved")).intValue())
                            .isZero();
                    assertThat(((Number) row.get("contract_remaining")).intValue())
                            .isEqualTo(5);
                    assertThat(((Number) row.get("contract_reserved")).intValue())
                            .isZero();
                });
        assertThat(admin.deactivatedTokens())
                .isEqualTo(core.deactivatedTokens())
                .hasSize(2);
        // 문서 경로 삭제를 적재할 때마다 커밋 뒤 파일 작업 회수를 깨운다. 관리자 탈퇴는 contract-ocr 소유 신호를 쓴다.
        assertThat(admin.storageReadySignals())
                .isEqualTo(core.storageReadySignals())
                .isEqualTo(3);
        assertThat(admin.otherEvents()).isEqualTo(core.otherEvents());
    }

    @Test
    void adminDeletionOfAppleUserRevokesTheStoredTokenAndLeavesTheSameDatabase() {
        long userId = seed(OAuthProvider.APPLE);

        RunResult core = runAndRollback(id -> userDeletionWriter.deleteAppleUser(id), userId);
        RunResult admin = runAndRollback(id -> adminUserService.deleteUser(ADMIN_ID, id), userId);

        assertThat(core.changedTables()).contains("apple_credentials");
        assertThat(admin.database()).isEqualTo(core.database());
        assertThat(admin.deactivatedTokens()).isEqualTo(core.deactivatedTokens());
        // 사용자 API가 암호화해 둔 Apple 토큰을 관리자 복호화로 읽어 철회를 요청한다.
        verify(appleTokenRevoker).revoke("apple-refresh-token-" + userId);
    }

    @Test
    void impersonationRefreshTokenIsStoredSoThatTheUserApiRotatesIt() {
        long userId = userRepository
                .save(User.builder()
                        .email(UUID.randomUUID() + "@example.com")
                        .provider(OAuthProvider.KAKAO)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();

        AdminImpersonationTokenResponse issued = adminUserService.issueImpersonationTokens(ADMIN_ID, userId);

        assertThat(jwtTokenCodec.parseUserId(issued.accessToken(), TokenType.ACCESS))
                .isEqualTo(userId);
        Map<String, Object> stored = jdbc.queryForMap(
                "SELECT user_id, expires_at, created_at, updated_at, deleted_at FROM refresh_tokens WHERE token_value = ?",
                issued.refreshToken());
        // 사용자 API가 토큰에서 읽는 만료 시각을 Asia/Seoul로 바꾼 값이 저장 값이다.
        LocalDateTime expiresAt = LocalDateTime.ofInstant(
                jwtTokenCodec.expiresAt(issued.refreshToken()).toInstant(), SEOUL);
        assertThat(stored)
                .containsEntry("user_id", userId)
                .containsEntry("expires_at", Timestamp.valueOf(expiresAt))
                .containsEntry("deleted_at", null);
        assertThat(stored.get("created_at")).isNotNull().isEqualTo(stored.get("updated_at"));

        TokenPair rotated = loginTokenIssuer.rotate(issued.refreshToken(), userId);

        assertThat(jdbc.queryForObject(
                        "SELECT deleted_at FROM refresh_tokens WHERE token_value = ?",
                        Timestamp.class,
                        issued.refreshToken()))
                .isNotNull();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM refresh_tokens WHERE token_value = ? AND deleted_at IS NULL",
                        Integer.class,
                        rotated.refreshToken()))
                .isOne();
    }

    @Test
    void notificationSettingsWrittenByAdminAreReadByTheUserPath() {
        long userId = userRepository
                .save(User.builder()
                        .email(UUID.randomUUID() + "@example.com")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.ONBOARDED)
                        .build())
                .getUserId();

        assertThat(userRepository.findById(userId).orElseThrow().getNotifyContractStart())
                .isFalse();
        adminUserService.updateNotifySettings(userId, new AdminUpdateNotifySettingsCommand(false, null, false, true));
        adminUserService.updateAlimtalkEnabled(userId, new AdminUpdateAlimtalkEnabledCommand(false));

        User user = userRepository.findByUserIdAndDeletedAtIsNull(userId).orElseThrow();
        assertThat(user.getNotifyDue()).isFalse();
        assertThat(user.getNotifyOverdue()).isTrue();
        assertThat(user.getNotifyContractExpiry()).isFalse();
        assertThat(user.getNotifyContractStart()).isTrue();
        assertThat(user.isAlimtalkEnabled()).isFalse();
        assertThat(user.getUserStatus()).isEqualTo(UserStatus.ONBOARDED);
    }

    @Test
    void signupRowsWithoutRoleAreReadAsUserAndAdminRoleChangeKeepsUserPathValues() {
        LocalDateTime now = LocalDateTime.of(2026, 9, 30, 9, 0);
        String memberEmail = UUID.randomUUID() + "@example.com";
        long memberId = userRepository
                .save(User.builder()
                        .email(memberEmail)
                        .provider(OAuthProvider.KAKAO)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();
        User removed = User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.KAKAO)
                .userStatus(UserStatus.VERIFIED)
                .build();
        removed.markDeleted(now);
        long removedId = userRepository.save(removed).getUserId();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            // 사용자 경로 가입은 role을 넣지 않으므로 V3 기본값 USER가 적용되고 관리자 매핑이 그 값을 읽는다.
            assertThat(adminUserAccountRepository
                            .findActiveAccess(memberId)
                            .map(AdminUserAccountRepository.ActiveAccess::getRole))
                    .contains(UserRole.USER);
            assertThat(adminUserAccountRepository.updateRole(memberId, UserRole.ADMIN, now.plusHours(1)))
                    .isEqualTo(1);
            // 삭제된 사용자는 사용자 경로가 남긴 삭제 표시를 관리자도 그대로 보고 바꾸지 않는다.
            assertThat(adminUserAccountRepository.updateRole(removedId, UserRole.ADMIN, now.plusHours(1)))
                    .isZero();
        });

        transaction.executeWithoutResult(status -> {
            AdminUserAccount account = entityManager.find(AdminUserAccount.class, memberId);
            assertThat(account.getRole()).isEqualTo(UserRole.ADMIN);
            assertThat(account.getUpdatedAt()).isEqualTo(now.plusHours(1));
            // 관리자 역할 변경이 사용자 경로가 읽는 값을 덮어쓰지 않는다.
            User member =
                    userRepository.findByUserIdAndDeletedAtIsNull(memberId).orElseThrow();
            assertThat(member.getEmail()).isEqualTo(memberEmail);
            assertThat(member.getNotifyDue()).isTrue();
            assertThat(member.isAlimtalkEnabled()).isTrue();
            assertThat(member.getUserStatus()).isEqualTo(UserStatus.VERIFIED);
        });
    }

    /** 탈퇴를 롤백하는 트랜잭션 안에서 실행하고 그 안에서 읽은 DB 상태와 발행 이벤트를 돌려준다. */
    private RunResult runAndRollback(Consumer<Long> deletion, long userId) {
        Map<String, Map<Object, Map<String, Object>>> baseline = readDatabase();
        applicationEvents.clear();
        RunResult[] result = new RunResult[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            LocalDateTime start = LocalDateTime.now(SEOUL).minusSeconds(1);
            deletion.accept(userId);
            entityManager.flush();
            Window window = new Window(start, LocalDateTime.now(SEOUL).plusSeconds(1));
            Map<String, Map<Object, Map<String, Object>>> current = readDatabase();
            result[0] = new RunResult(
                    normalize(baseline, current, window),
                    changedTables(baseline, current),
                    deactivatedTokens(),
                    storageReadySignals(),
                    otherEvents());
            status.setRollbackOnly();
        });
        // 롤백으로 다음 실행이 같은 시드에서 시작한다.
        assertThat(readDatabase()).isEqualTo(baseline);
        return result[0];
    }

    private List<String> deactivatedTokens() {
        List<String> tokens = new ArrayList<>();
        applicationEvents.stream(FcmTokenDeactivatedEvent.class)
                .forEach(event ->
                        tokens.add(event.token() + "/" + event.platform().name()));
        applicationEvents.stream(AdminFcmTokenDeactivatedEvent.class)
                .forEach(event ->
                        tokens.add(event.token() + "/" + event.platform().name()));
        return tokens;
    }

    /**
     * 파일 작업 회수를 깨우는 신호 수다. 사용자 탈퇴는 core 신호를, 관리자 탈퇴는 같은 행을 같은 규칙으로 처리하는 contract-ocr 회수의
     * 신호를 발행한다.
     */
    private long storageReadySignals() {
        return applicationEvents.stream(ContractStorageReadyEvent.class).count()
                + applicationEvents.stream(ContractOcrStorageReadyEvent.class).count();
    }

    /** 토큰 비활성화·파일 작업 회수 신호 외의 업무 이벤트 타입 목록이다. */
    private List<String> otherEvents() {
        return applicationEvents.stream(Object.class)
                .filter(event -> !(event instanceof ApplicationEvent))
                .filter(event -> !(event instanceof FcmTokenDeactivatedEvent))
                .filter(event -> !(event instanceof AdminFcmTokenDeactivatedEvent))
                .filter(event -> !(event instanceof ContractStorageReadyEvent))
                .filter(event -> !(event instanceof ContractOcrStorageReadyEvent))
                .map(event -> event.getClass().getName())
                .toList();
    }

    private Map<String, Map<Object, Map<String, Object>>> readDatabase() {
        Map<String, Map<Object, Map<String, Object>>> database = new TreeMap<>();
        for (String table : jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
                """, String.class)) {
            Map<Object, Map<String, Object>> rows = new LinkedHashMap<>();
            int index = 0;
            for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1")) {
                // 첫 컬럼이 식별자가 아닌 메타데이터 테이블은 정렬 순서로 행을 맞춘다.
                Object key = table.startsWith("batch_")
                        ? index++
                        : row.values().iterator().next();
                rows.put(key, row);
            }
            database.put(table, rows);
        }
        return database;
    }

    private static List<String> changedTables(
            Map<String, Map<Object, Map<String, Object>>> baseline,
            Map<String, Map<Object, Map<String, Object>>> current) {
        return current.keySet().stream()
                .filter(table -> !Objects.equals(baseline.get(table), current.get(table)))
                .toList();
    }

    /** 바뀐 값만 시간대 의미로 바꾸고, 새로 생긴 행은 식별자를 빼 순서와 무관하게 비교한다. */
    private static Map<String, TableState> normalize(
            Map<String, Map<Object, Map<String, Object>>> baseline,
            Map<String, Map<Object, Map<String, Object>>> current,
            Window window) {
        Map<String, TableState> states = new TreeMap<>();
        current.forEach((table, rows) -> {
            Map<Object, Map<String, Object>> before = baseline.get(table);
            Map<Object, Map<String, Object>> kept = new TreeMap<>(Comparator.comparing(Object::toString));
            List<String> added = new ArrayList<>();
            rows.forEach((id, row) -> {
                Map<String, Object> previous = before.get(id);
                if (previous == null) {
                    Map<String, Object> created = new TreeMap<>();
                    row.entrySet().stream()
                            .skip(1)
                            .forEach(entry -> created.put(entry.getKey(), window.classify(entry.getValue(), null)));
                    added.add(created.toString());
                    return;
                }
                Map<String, Object> normalized = new TreeMap<>();
                row.forEach((column, value) -> normalized.put(column, window.classify(value, previous.get(column))));
                kept.put(id, normalized);
            });
            List<Object> removed = before.keySet().stream()
                    .filter(id -> !rows.containsKey(id))
                    .map(Object::toString)
                    .sorted()
                    .map(Object.class::cast)
                    .toList();
            added.sort(Comparator.naturalOrder());
            states.put(table, new TableState(kept, added, removed));
        });
        return states;
    }

    private long seed(OAuthProvider provider) {
        Long[] seeded = new Long[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> seeded[0] = seedUser(provider));
        return seeded[0];
    }

    @Test
    void adminGrantsAndSelectedRevocationProduceTheSameUserPathEntitlement() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            long userId = userRepository
                    .save(User.builder()
                            .email(UUID.randomUUID() + "@example.com")
                            .provider(OAuthProvider.GOOGLE)
                            .userStatus(UserStatus.VERIFIED)
                            .build())
                    .getUserId();
            Instant expiresAt = Instant.now().plusSeconds(3600);
            var temporary =
                    adminSubscriptionGrantWriter.grant(userId, ADMIN_ID, false, expiresAt, "기간제 지원", "temporary");
            var permanent = adminSubscriptionGrantWriter.grant(userId, ADMIN_ID, true, null, "영구 지원", "permanent");
            entityManager.flush();
            entityManager.clear();

            var userAccess = subscriptionUseCase.getSubscription(userId).effectiveAccess();
            var adminAccess = adminSubscriptionReader.read(userId).effectiveAccess();
            assertThat(userAccess.active()).isTrue();
            assertThat(userAccess.permanent()).isTrue();
            assertThat(userAccess.validUntil()).isNull();
            assertThat(userAccess.tier()).isEqualTo(adminAccess.tier());
            assertThat(userAccess.sources()).isEqualTo(adminAccess.sources());

            adminSubscriptionGrantWriter.revoke(userId, permanent.grantId(), ADMIN_ID, "영구 지원 종료");
            entityManager.flush();
            entityManager.clear();
            userAccess = subscriptionUseCase.getSubscription(userId).effectiveAccess();
            adminAccess = adminSubscriptionReader.read(userId).effectiveAccess();
            assertThat(userAccess.active()).isTrue();
            assertThat(userAccess.permanent()).isFalse();
            assertThat(userAccess.validUntil()).isEqualTo(temporary.expiresAt());
            assertThat(userAccess.validUntil()).isEqualTo(adminAccess.validUntil());
            status.setRollbackOnly();
        });
    }

    @Test
    void storeGraceLeaseAndServerGrantsAreCombinedWithoutAddingTheirPeriods() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            long userId = userRepository
                    .save(User.builder()
                            .email(UUID.randomUUID() + "@example.com")
                            .provider(OAuthProvider.GOOGLE)
                            .userStatus(UserStatus.VERIFIED)
                            .build())
                    .getUserId();
            Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            Instant graceUntil = now.plusSeconds(1800);
            Instant grantUntil = now.plusSeconds(3600);
            LocalDateTime audit = LocalDateTime.now(SEOUL);
            jdbc.update(
                    """
                    INSERT INTO store_subscriptions (user_id, environment, revenuecat_subscription_id, product_id,
                        product_identifier, plan, store, status, gives_access, auto_renewal_status, current_period_end,
                        access_end, verified_access_until, fetched_at, applied_generation, created_at, updated_at)
                    VALUES (?, 'PRODUCTION', ?, 'product', 'landy_pro:annual', 'ANNUAL', 'PLAY_STORE', 'IN_GRACE_PERIOD',
                        TRUE, 'WILL_RENEW', ?, ?, ?, ?, 1, ?, ?)
                    """,
                    userId,
                    UUID.randomUUID().toString(),
                    now.minusSeconds(60).atOffset(ZoneOffset.UTC),
                    now.minusSeconds(60).atOffset(ZoneOffset.UTC),
                    graceUntil.atOffset(ZoneOffset.UTC),
                    now.atOffset(ZoneOffset.UTC),
                    audit,
                    audit);
            var grant = adminSubscriptionGrantWriter.grant(userId, ADMIN_ID, false, grantUntil, "기간제 지원", "temporary");
            entityManager.flush();
            entityManager.clear();
            assertAccessParity(userId);
            var access = subscriptionUseCase.getSubscription(userId).effectiveAccess();
            assertThat(access.sources()).containsExactly("REVENUECAT", "SERVER_GRANT");
            assertThat(access.validUntil()).isEqualTo(grantUntil);
            assertThat(access.verificationRequiredAt()).isNull();

            adminSubscriptionGrantWriter.revoke(userId, grant.grantId(), ADMIN_ID, "지원 종료");
            entityManager.flush();
            entityManager.clear();
            assertAccessParity(userId);
            access = subscriptionUseCase.getSubscription(userId).effectiveAccess();
            assertThat(access.validUntil()).isEqualTo(graceUntil);
            assertThat(access.verificationRequiredAt()).isEqualTo(graceUntil);

            jdbc.update(
                    "UPDATE store_subscriptions SET verified_access_until = ? WHERE user_id = ?",
                    now.minusSeconds(1).atOffset(ZoneOffset.UTC),
                    userId);
            entityManager.clear();
            assertAccessParity(userId);
            access = subscriptionUseCase.getSubscription(userId).effectiveAccess();
            // 이 suite는 원천 연동을 끈 실행이다. 재확인할 수 없는 동안 지난 확인 기간은 두 경로 모두 FREE로 판정한다.
            // 연동을 켰을 때의 확인 대기(UNKNOWN)는 core·관리자 판정 단위 테스트가 각각 지킨다.
            assertThat(access.tier()).isEqualTo("FREE");
            assertThat(access.active()).isFalse();
            assertThat(access.verificationState()).isEqualTo("VERIFIED");
            status.setRollbackOnly();
        });
    }

    @Test
    void reviewAccountSandboxSubscriptionIsHonouredByBothReadersWhileOrdinaryAccountsIgnoreSandbox() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // 심사자는 제출마다 예약 번호로 새 계정을 만들므로 UUID 목록 대신 번호 대역으로 Sandbox를 허용한다.
            long reviewer = saveSandboxSubscriber("010-0000-0000");
            long ordinary = saveSandboxSubscriber("010-1111-2222");
            entityManager.flush();
            entityManager.clear();

            assertAccessParity(reviewer);
            assertAccessParity(ordinary);
            var reviewerAccess = subscriptionUseCase.getSubscription(reviewer).effectiveAccess();
            assertThat(reviewerAccess.tier()).isEqualTo("PRO");
            assertThat(reviewerAccess.sources()).containsExactly("REVENUECAT");
            var ordinaryAccess = subscriptionUseCase.getSubscription(ordinary).effectiveAccess();
            assertThat(ordinaryAccess.active()).isFalse();
            assertThat(ordinaryAccess.sources()).isEmpty();
            status.setRollbackOnly();
        });
    }

    private long saveSandboxSubscriber(String phone) {
        long userId = userRepository
                .save(User.builder()
                        .email(UUID.randomUUID() + "@example.com")
                        .phone(phone)
                        .provider(OAuthProvider.APPLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();
        LocalDateTime audit = LocalDateTime.now(SEOUL);
        jdbc.update(
                """
                INSERT INTO store_subscriptions (user_id, environment, revenuecat_subscription_id, product_id,
                    product_identifier, plan, store, status, gives_access, auto_renewal_status,
                    current_period_end, access_end, fetched_at, applied_generation, created_at, updated_at)
                VALUES (?, 'SANDBOX', ?, 'product', 'landy_pro_monthly', 'MONTHLY', 'APP_STORE', 'ACTIVE', TRUE,
                    'WILL_RENEW', ?, ?, ?, 1, ?, ?)
                """,
                userId,
                UUID.randomUUID().toString(),
                FAR_FUTURE.atOffset(ZoneOffset.UTC),
                FAR_FUTURE.atOffset(ZoneOffset.UTC),
                Instant.now().atOffset(ZoneOffset.UTC),
                audit,
                audit);
        return userId;
    }

    private void assertAccessParity(long userId) {
        var userAccess = subscriptionUseCase.getSubscription(userId).effectiveAccess();
        var adminAccess = adminSubscriptionReader.read(userId).effectiveAccess();
        assertThat(adminAccess.tier()).isEqualTo(userAccess.tier());
        assertThat(adminAccess.active()).isEqualTo(userAccess.active());
        assertThat(adminAccess.permanent()).isEqualTo(userAccess.permanent());
        assertThat(adminAccess.validUntil()).isEqualTo(userAccess.validUntil());
        assertThat(adminAccess.verificationRequiredAt()).isEqualTo(userAccess.verificationRequiredAt());
        assertThat(adminAccess.verificationState()).isEqualTo(userAccess.verificationState());
        assertThat(adminAccess.sources()).isEqualTo(userAccess.sources());
    }

    /** 사용자 경로의 엔티티·저장소로 소유 데이터를 만든다. core가 엔티티 없이 다루는 테이블만 SQL로 넣는다. */
    private long seedUser(OAuthProvider provider) {
        User user = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(provider)
                .userStatus(UserStatus.VERIFIED)
                .build());
        long userId = user.getUserId();
        LocalDateTime now = LocalDateTime.now(SEOUL);
        Instant callStart = now.atZone(SEOUL).toInstant();
        entityManager.persist(new TranslationProviderCall(userId, callStart, callStart.plusSeconds(30)));

        refreshTokenRepository.upsertActiveToken(userId, "refresh-" + UUID.randomUUID(), FAR_FUTURE);
        phoneVerificationRepository.save(PhoneVerification.create(userId, "010-1234-5678", "123456", FAR_FUTURE));
        String encryptedAppleToken =
                new AppleTokenCipher(APPLE_TOKEN_ENCRYPTION_KEY).encrypt("apple-refresh-token-" + userId);
        appleCredentialRepository.save(
                AppleCredential.create(userId, "apple-" + UUID.randomUUID(), encryptedAppleToken));

        Property property = propertyRepository.save(
                Property.builder().userId(userId).name("행복빌라").address("서울").build());
        Room room = roomRepository.save(Room.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .name("101")
                .build());
        roomMemoRepository.save(RoomMemo.builder()
                .userId(userId)
                .roomId(room.getRoomId())
                .content("메모")
                .build());
        Tenant tenant = tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .roomId(room.getRoomId())
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .depositAmount(10_000_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2027, 1, 1))
                .build());
        tenantBillingPolicyRepository.save(TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .paymentDay(5)
                .build());
        paymentRepository.save(Payment.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .billingMonth(LocalDate.of(2026, 1, 1))
                .paidAt(LocalDate.of(2026, 1, 5))
                .amount(550_000L)
                .rentAmount(500_000L)
                .maintenanceAmount(50_000L)
                .paymentSource(PaymentSource.MANUAL)
                .build());
        Room parkingRoom = roomRepository.save(Room.forParking(userId, property.getPropertyId()));
        Tenant parkingContract = tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .roomId(parkingRoom.getRoomId())
                .contractType(ContractType.PARKING)
                .vehicleNumber("12가3456")
                .name("외부 주차 이용자")
                .phone("010-9999-9999")
                .rentPrice(100_000L)
                .maintenanceFee(0L)
                .depositAmount(0L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .build());
        tenantBillingPolicyRepository.save(TenantBillingPolicy.builder()
                .tenantId(parkingContract.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(100_000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .build());
        jdbc.update("""
                INSERT INTO expenses (is_recurring, user_id, property_id, room_id, amount, category, recurrence_frequency,
                                      recurrence_interval, recurrence_anchor_date, recurrence_effective_from,
                                      created_at, updated_at)
                VALUES (TRUE, ?, ?, ?, 10000, 'UTILITIES', 'MONTHLY', 1, DATE '2026-09-15', DATE '2026-09-15', ?, ?)
                """, userId, property.getPropertyId(), room.getRoomId(), now, now);
        jdbc.update("""
                INSERT INTO expense_exceptions (recurrence_root_id, scheduled_date, exception_type, created_at, updated_at)
                SELECT expense_id, DATE '2026-10-15', 'SKIP', ?, ? FROM expenses WHERE is_recurring AND user_id = ?
                """, now, now, userId);
        jdbc.update("""
                INSERT INTO alimtalks (user_id, recipient_type, recipient_id, type, trigger_source, billing_month,
                                       target_date, amount, created_at, updated_at)
                VALUES (?, 'TENANT', ?, 'DUE', 'SCHEDULED', DATE '2026-01-01', DATE '2026-01-05', 550000, ?, ?)
                """, userId, tenant.getTenantId(), now, now);
        jdbc.update("""
                INSERT INTO alimtalk_outbox (alimtalk_id, status, created_at, updated_at)
                SELECT alimtalk_id, 'SENT', ?, ? FROM alimtalks WHERE user_id = ?
                """, now, now, userId);
        seedUsage(userId, tenant.getTenantId(), now);

        Notification notification = notificationRepository.save(Notification.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .title("납부일 알림")
                .content("content")
                .type(NotificationType.DUE)
                .targetDate(LocalDate.of(2026, 1, 5))
                .daysAfterDueDate(0)
                .sentAt(now)
                .build());
        FcmToken androidToken = fcmTokenRepository.save(FcmToken.builder()
                .userId(userId)
                .value("android-" + UUID.randomUUID())
                .platform(Platform.ANDROID)
                .build());
        fcmTokenRepository.save(FcmToken.builder()
                .userId(userId)
                .value("ios-" + UUID.randomUUID())
                .platform(Platform.IOS)
                .build());
        notificationOutboxEventRepository.save(NotificationOutboxEvent.builder()
                .notificationId(notification.getNotificationId())
                .userId(userId)
                .fcmTokenId(androidToken.getFcmTokenId())
                .tokenValue(androidToken.getValue())
                .build());
        jdbc.update("""
                INSERT INTO user_overdue_reminder_settings (user_id, days_after_due_date, enabled, created_at, updated_at)
                VALUES (?, 1, TRUE, ?, ?)
                """, userId, now, now);
        jdbc.update(
                "INSERT INTO legacy_feedbacks (user_id, content, created_at, updated_at) VALUES (?, '피드백', ?, ?)",
                userId,
                now,
                now);

        SmsTemplate template = smsTemplateRepository.save(SmsTemplate.builder()
                .userId(userId)
                .name("독촉")
                .body("납부 부탁드립니다")
                .build());
        SmsHistory history = smsHistoryRepository.save(SmsHistory.builder()
                .userId(userId)
                .smsTemplateId(template.getSmsTemplateId())
                .title("독촉")
                .body("납부 부탁드립니다")
                .build());
        smsRecipientRepository.save(SmsRecipient.builder()
                .smsHistoryId(history.getSmsHistoryId())
                .tenantId(tenant.getTenantId())
                .propertyId(property.getPropertyId())
                .propertyName("행복빌라")
                .tenantName("홍길동")
                .roomNumber("101")
                .build());

        for (LocalDateTime deletedAt : new LocalDateTime[] {null, now.minusDays(2)}) {
            Long contactId = jdbc.queryForObject("""
                    INSERT INTO management_contacts (user_id, name, phone, created_at, updated_at, deleted_at)
                    VALUES (?, '전기 업체', '0212345678', ?, ?, ?) RETURNING management_contact_id
                    """, Long.class, userId, now, now, deletedAt);
            jdbc.update("""
                    INSERT INTO management_contact_properties (management_contact_id, property_id, created_at, updated_at)
                    VALUES (?, ?, ?, ?)
                    """, contactId, property.getPropertyId(), now, now);
        }
        seedMaintenance(userId, property.getPropertyId(), now);
        seedContract(userId, property.getPropertyId(), now);
        seedSubscription(userId, now);
        return userId;
    }

    /**
     * 탈퇴가 정산해야 하는 무료 횟수 예약이다. 제출 전(READY) 알림톡은 반환, 제출된(PENDING) 알림톡은 소비, 검수 전 문서는 반환으로
     * 두 탈퇴가 같은 원장을 남겨야 한다.
     */
    private void seedUsage(long userId, long tenantId, LocalDateTime now) {
        jdbc.update("""
                INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining,
                    contract_reserved, created_at, updated_at)
                VALUES (?, 30, 28, 2, 4, 1, ?, ?)
                """, userId, now, now);
        for (String status : List.of("READY", "PENDING")) {
            // 같은 수신자·유형·날짜는 유일하므로 시도마다 다른 날짜를 둔다.
            LocalDate targetDate = LocalDate.of(2026, 2, status.equals("READY") ? 6 : 7);
            long alimtalkId = jdbc.queryForObject("""
                    INSERT INTO alimtalks (user_id, recipient_type, recipient_id, type, trigger_source, billing_month,
                                           target_date, amount, created_at, updated_at)
                    VALUES (?, 'TENANT', ?, 'OVERDUE', 'MANUAL', DATE '2026-02-01', ?, 550000, ?, ?)
                    RETURNING alimtalk_id
                    """, Long.class, userId, tenantId, targetDate, now, now);
            jdbc.update("""
                    INSERT INTO alimtalk_outbox (alimtalk_id, status, created_at, updated_at) VALUES (?, ?, ?, ?)
                    """, alimtalkId, status, now, now);
            jdbc.update("""
                    INSERT INTO usage_reservations (user_id, feature, resource_key, unlimited, status, created_at, updated_at)
                    VALUES (?, 'ALIMTALK', ?, FALSE, 'RESERVED', ?, ?)
                    """, userId, Long.toString(alimtalkId), now, now);
        }
    }

    private void seedSubscription(long userId, LocalDateTime now) {
        var start = Instant.parse("2026-01-01T00:00:00Z").atOffset(ZoneOffset.UTC);
        var future = FAR_FUTURE.atOffset(ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO subscription_grants (user_id, starts_at, permanent, created_by_kind,
                    created_by_admin_id, reason, request_key, created_at, updated_at)
                VALUES (?, ?, TRUE, 'ADMIN', 0, '운영 지원', ?, ?, ?)
                """, userId, start, UUID.randomUUID().toString(), now, now);
        jdbc.update("""
                INSERT INTO store_subscriptions (user_id, environment, revenuecat_subscription_id, product_id,
                    product_identifier, plan, store, status, gives_access, auto_renewal_status,
                    current_period_end, access_end, fetched_at, applied_generation, created_at, updated_at)
                VALUES (?, 'PRODUCTION', ?, 'product', 'landy_pro:monthly', 'MONTHLY', 'PLAY_STORE', 'ACTIVE', TRUE,
                    'WILL_RENEW', ?, ?, ?, 1, ?, ?)
                """, userId, UUID.randomUUID().toString(), future, future, start, now, now);
        long eventId =
                jdbc.queryForObject("""
                INSERT INTO revenuecat_webhook_events (project_id, event_id, environment, event_type, payload_hash,
                    raw_payload, target_user_ids, state, created_at, updated_at)
                VALUES ('project', ?, 'PRODUCTION', 'TRANSFER', 'hash', '{"event":"TRANSFER"}', ?, 'QUEUED', ?, ?)
                RETURNING revenuecat_webhook_event_id
                """, Long.class, UUID.randomUUID().toString(), Long.toString(userId), now, now);
        long operationId = jdbc.queryForObject(
                """
                INSERT INTO subscription_ownership_operations (environment, dedup_key, member_user_ids,
                    source_webhook_event_id, state, claim_token, lease_until, next_attempt_at, created_at, updated_at)
                VALUES ('PRODUCTION', ?, ?, ?, 'PROCESSING', ?, ?, ?, ?, ?)
                RETURNING subscription_ownership_operation_id
                """,
                Long.class,
                UUID.randomUUID().toString(),
                Long.toString(userId),
                eventId,
                UUID.randomUUID(),
                future,
                future,
                now,
                now);
        jdbc.update("""
                INSERT INTO subscription_sync_requests (user_id, environment, requested_generation, applied_generation,
                    claimed_generation, claim_token, lease_until, state, group_operation_id, next_attempt_at, created_at, updated_at)
                VALUES (?, 'PRODUCTION', 1, 0, 1, ?, ?, 'PROCESSING', ?, ?, ?, ?)
                """, userId, UUID.randomUUID(), future, operationId, future, now, now);
        jdbc.update("""
                INSERT INTO subscription_sync_receipts (user_id, environment, request_key, requested_generation, created_at, updated_at)
                VALUES (?, 'PRODUCTION', ?, 1, ?, ?)
                """, userId, UUID.randomUUID().toString(), now, now);
    }

    private void seedMaintenance(long userId, long propertyId, LocalDateTime now) {
        Long requestId = jdbc.queryForObject("""
                INSERT INTO maintenance_requests (user_id, property_id, status, created_at, updated_at)
                VALUES (?, ?, 'COLLECTING', ?, ?) RETURNING request_id
                """, Long.class, userId, propertyId, now, now);
        Long vendorId = jdbc.queryForObject(
                "INSERT INTO maintenance_vendors (name, created_at, updated_at) VALUES ('업체', ?, ?) RETURNING vendor_id",
                Long.class,
                now,
                now);
        Long quoteId = jdbc.queryForObject("""
                INSERT INTO maintenance_quotes (request_id, vendor_id, vendor_name_snapshot, created_at, updated_at)
                VALUES (?, ?, '업체', ?, ?) RETURNING quote_id
                """, Long.class, requestId, vendorId, now, now);
        jdbc.update("""
                INSERT INTO maintenance_quote_corrections (request_id, quote_id, revision, reason, before_response,
                                                           after_response, corrected_at, corrected_by_user_id,
                                                           created_at, updated_at)
                VALUES (?, ?, 1, '오타', '{}'::jsonb, '{}'::jsonb, ?, 1, ?, ?)
                """, requestId, quoteId, now, now, now);
        for (String status : new String[] {"READY", "PURGED"}) {
            jdbc.update("""
                    INSERT INTO maintenance_request_photos (request_id, user_id, storage_key, content_type, size_bytes,
                                                            status, created_at, updated_at)
                    VALUES (?, ?, ?, 'image/jpeg', 100, ?, ?, ?)
                    """, requestId, userId, "photos/" + UUID.randomUUID(), status, now, now);
        }
    }

    private void seedContract(long userId, long propertyId, LocalDateTime now) {
        UUID jobId = UUID.randomUUID();
        Instant farFuture = FAR_FUTURE.toInstant(ZoneOffset.UTC);
        contractJobRepository.save(ContractJob.create(jobId, userId, propertyId, Instant.now(), farFuture));
        UUID activeDocumentId = UUID.randomUUID();
        ContractStoredDocument activeDocument =
                storedDocumentRepository.save(ContractDocumentStateFixture.storingDocument(
                        activeDocumentId,
                        userId,
                        propertyId,
                        keyFactory.documentPrefix(userId, jobId.toString(), activeDocumentId.toString())));
        activeDocument.activate(new ContractArtifactReference("key", "version", "checksum"), 0);
        UUID storingDocumentId = UUID.randomUUID();
        storedDocumentRepository.save(ContractDocumentStateFixture.storingDocument(
                storingDocumentId,
                userId,
                propertyId,
                keyFactory.documentPrefix(userId, jobId.toString(), storingDocumentId.toString())));
        UUID workflowOnlyDocumentId = UUID.randomUUID();
        contractDocumentRepository.save(ContractDocument.create(workflowOnlyDocumentId, jobId, userId, propertyId, 0));
        contractDocumentRepository.save(ContractDocument.create(activeDocumentId, jobId, userId, propertyId, 1));
        // 검수 전 문서의 예약은 탈퇴가 반환해야 재가입 계정이 남은 횟수를 온전히 이어받는다.
        jdbc.update("""
                INSERT INTO usage_reservations (user_id, feature, resource_key, unlimited, status, created_at, updated_at)
                VALUES (?, 'CONTRACT_REGISTRATION', ?, FALSE, 'RESERVED', ?, ?)
                """, userId, workflowOnlyDocumentId.toString(), now, now);
        // 승격 대기 중 탈퇴하는 경합이다. 커밋 뒤 회수가 먼저 처리하지 않도록 실행 시각을 먼 미래로 둔다.
        jdbc.update("""
                INSERT INTO contract_storage_outbox (operation_key, operation_type, status, document_public_id,
                                                         payload_json, available_at, created_at, updated_at)
                VALUES (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, '{}', ?, ?, ?)
                """, "PROMOTE:DRAFT:" + activeDocumentId + ":1", activeDocumentId, FAR_FUTURE, now, now);
        jdbc.update(
                """
                INSERT INTO contract_ocr_analyses (analysis_public_id, document_public_id, user_id, requested_by, status,
                                                   requested_at, deadline_at, source_payload_json, result_json,
                                                   created_at, updated_at)
                VALUES (?, ?, ?, 1, 'SUCCEEDED', ?, ?, '{"phone":"01012345678"}', '{"name":"임차인"}', ?, ?)
                """,
                UUID.randomUUID(),
                activeDocumentId,
                userId,
                Timestamp.valueOf(now),
                Timestamp.valueOf(FAR_FUTURE),
                now,
                now);
    }

    private record RunResult(
            Map<String, TableState> database,
            List<String> changedTables,
            List<String> deactivatedTokens,
            long storageReadySignals,
            List<String> otherEvents) {}

    private record TableState(Map<Object, Map<String, Object>> kept, List<String> added, List<Object> removed) {}

    /** 탈퇴가 쓴 시각을 Asia/Seoul 현재 시각인지 UTC 현재 시각인지로 분류한다. */
    private record Window(LocalDateTime seoulStart, LocalDateTime seoulEnd) {

        Object classify(Object value, Object previous) {
            if (Objects.equals(value, previous) || !(value instanceof Timestamp timestamp)) {
                return value;
            }
            LocalDateTime written = timestamp.toLocalDateTime();
            if (!written.isBefore(seoulStart) && !written.isAfter(seoulEnd)) {
                return "<now:Asia/Seoul>";
            }
            LocalDateTime utcStart =
                    seoulStart.atZone(SEOUL).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            LocalDateTime utcEnd =
                    seoulEnd.atZone(SEOUL).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            if (!written.isBefore(utcStart) && !written.isAfter(utcEnd)) {
                return "<now:UTC>";
            }
            return value;
        }
    }
}
