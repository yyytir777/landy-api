package com.landy.core.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.domain.entity.PhoneVerification;
import com.landy.core.auth.implementation.AppleCredentialReader;
import com.landy.core.auth.implementation.AppleCredentialRemover;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.auth.infra.persistence.PhoneVerificationRepository;
import com.landy.core.auth.infra.persistence.RefreshTokenRepository;
import com.landy.core.fixture.ContractAnalysisRetentionTestFixture;
import com.landy.core.fixture.ContractDocumentStateFixture;
import com.landy.core.fixture.LegacyContractOutboxTestFixture;
import com.landy.core.fixture.RefreshTokenFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.implementation.device.FcmTokenManager;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxAppender;
import com.landy.core.rental.contract.infra.persistence.ContractAnalysisRetentionRepository;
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
import com.landy.core.subscription.implementation.SubscriptionAccessReader;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;
import com.landy.core.support.CoreJpaTest;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.domain.type.WithdrawalReason;
import com.landy.core.user.domain.vo.UserWithdrawalFeedback;
import com.landy.core.user.implementation.AccountDeletionCoordinator;
import com.landy.core.user.implementation.UserDeletionWriter;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.implementation.UserWriter;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.core.user.infra.subscription.SubscriptionUserAccountAdapter;
import com.landy.core.user.infra.usage.UsageUserAccountAdapter;

/**
 * 탈퇴 lifecycle의 raw SQL을 실제 스키마 위에서 실행해 테이블별 처리
 * (soft delete / 보존 / 물리 삭제 / DELETING 전환 + purge 적재)와
 * UserDataRetentionPolicy의 선언이 구현과 일치하는지 잠근다.
 */
@CoreJpaTest
@EnableConfigurationProperties(RevenueCatProperties.class)
@Import({
    UserDeletionWriter.class,
    UserReader.class,
    UserWriter.class,
    AccountDeletionCoordinator.class,
    ContractAnalysisRetentionRepository.class,
    AppleCredentialReader.class,
    AppleCredentialRemover.class,
    FcmTokenManager.class,
    ContractDocumentKeyFactory.class,
    ContractStorageOutboxAppender.class,
    // 탈퇴가 취소하는 업무의 무료 횟수 예약을 같은 트랜잭션에서 정산하는 사용량 계층이다.
    UsageAllowanceManager.class,
    SubscriptionAccessReader.class,
    SubscriptionUserAccountAdapter.class,
    UsageUserAccountAdapter.class,
    AccountDeletionLifecycleIntegrationTest.LifecycleConfiguration.class
})
@Transactional
class AccountDeletionLifecycleIntegrationTest {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private UserDeletionWriter localDeletion;

    @Autowired
    private AccountDeletionCoordinator accountDeletionCoordinator;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
    private ContractStorageOutboxAppender contractStorageOutboxAppender;

    private Long userId;
    private Long smsHistoryId;
    private UUID activeDocumentId;
    private UUID storingDocumentId;
    private UUID jobPublicId;
    private UUID workflowOnlyDocumentId;

    @BeforeEach
    void createLegacyTables() {
        LegacyContractOutboxTestFixture.createTable(jdbcTemplate);
        ContractAnalysisRetentionTestFixture.createTable(jdbcTemplate);
        jdbcTemplate.execute("""
            CREATE TABLE IF NOT EXISTS user_overdue_reminder_settings (
                user_overdue_reminder_setting_id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                user_id BIGINT NOT NULL,
                days_after_due_date INTEGER NOT NULL,
                enabled BOOLEAN NOT NULL,
                created_at TIMESTAMP(6) NOT NULL,
                updated_at TIMESTAMP(6) NOT NULL,
                deleted_at TIMESTAMP(6)
            )
            """);
    }

    private void seedUserOwnedRows() {
        User user = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = user.getUserId();
        LocalDateTime now = LocalDateTime.now();

        jdbcTemplate.update("""
            INSERT INTO user_overdue_reminder_settings (
                user_id, days_after_due_date, enabled, created_at, updated_at
            ) VALUES (?, 1, TRUE, ?, ?)
            """, userId, now, now);

        refreshTokenRepository.save(RefreshTokenFixture.create(userId, "refresh-token-value", now.plusDays(14)));
        phoneVerificationRepository.save(
                PhoneVerification.create(userId, "010-1234-5678", "123456", now.plusMinutes(3)));
        appleCredentialRepository.save(AppleCredential.create(userId, "apple-subject", "encrypted-refresh-token"));

        Property property = propertyRepository.save(
                Property.builder().userId(userId).name("행복빌라").address("서울").build());
        Room room = roomRepository.save(Room.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .name("101")
                .build());
        for (LocalDateTime deletedAt : new LocalDateTime[] {null, now.minusDays(2)}) {
            jdbcTemplate.update("""
                    INSERT INTO management_contacts (user_id, name, phone, created_at, updated_at, deleted_at)
                    VALUES (?, '전기 업체', '0212345678', ?, ?, ?)
                    """, userId, now, now, deletedAt);
        }
        jdbcTemplate.update("""
                INSERT INTO management_contact_properties (management_contact_id, property_id, created_at, updated_at)
                SELECT management_contact_id, ?, ?, ? FROM management_contacts WHERE user_id = ?
                """, property.getPropertyId(), now, now, userId);
        jdbcTemplate.update("""
                INSERT INTO expenses (is_recurring, user_id, property_id, room_id, amount, category,
                    recurrence_frequency, recurrence_interval, recurrence_anchor_date, recurrence_effective_from, created_at, updated_at)
                VALUES (true, ?, ?, ?, 10000, 'UTILITIES', 'MONTHLY', 1, '2026-09-15', '2026-09-15', ?, ?)
                """, userId, property.getPropertyId(), room.getRoomId(), now, now);
        jdbcTemplate.update("""
                INSERT INTO expense_exceptions (recurrence_root_id, scheduled_date, exception_type, created_at, updated_at)
                SELECT expense_id, '2026-10-15', 'SKIP', ?, ? FROM expenses WHERE is_recurring=true AND user_id = ?
                """, now, now, userId);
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
        // 알림톡 접수 이력도 rental lifecycle의 soft delete 대상이다. 씨앗이 없으면 그 구문이 테스트를 지나가지 않는다.
        jdbcTemplate.update("""
                INSERT INTO alimtalks (
                    user_id, recipient_type, recipient_id, type, trigger_source, billing_month, target_date,
                    amount, created_at, updated_at
                ) VALUES (?, 'TENANT', ?, 'DUE', 'SCHEDULED', '2026-01-01', '2026-01-05', 550000, ?, ?)
                """, userId, tenant.getTenantId(), now, now);
        jdbcTemplate.update("""
                INSERT INTO alimtalk_outbox (alimtalk_id, status, created_at, updated_at)
                SELECT alimtalk_id, 'SENT', ?, ? FROM alimtalks WHERE user_id = ?
                """, now, now, userId);
        seedOpenUsageReservations(tenant.getTenantId(), now);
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
        paymentRepository.save(Payment.builder()
                .userId(userId)
                .tenantId(parkingContract.getTenantId())
                .billingMonth(LocalDate.of(2026, 1, 1))
                .paidAt(LocalDate.of(2026, 1, 5))
                .amount(100_000L)
                .rentAmount(100_000L)
                .maintenanceAmount(0L)
                .paymentSource(PaymentSource.MANUAL)
                .build());

        Notification notification = notificationRepository.save(Notification.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .title("납부일 알림")
                .content("content")
                .type(NotificationType.DUE)
                .targetDate(LocalDate.of(2026, 1, 5))
                .sentAt(now)
                .build());
        notificationRepository.save(Notification.builder()
                .userId(userId)
                .tenantId(parkingContract.getTenantId())
                .title("주차비 납부일 알림")
                .content("A-01 주차면 외부 주차 이용자님의 납부일이에요.")
                .type(NotificationType.DUE)
                .targetDate(LocalDate.of(2026, 1, 5))
                .sentAt(now)
                .build());
        FcmToken fcmToken = fcmTokenRepository.save(FcmToken.builder()
                .userId(userId)
                .value(UUID.randomUUID().toString())
                .platform(Platform.ANDROID)
                .build());
        notificationOutboxEventRepository.save(NotificationOutboxEvent.builder()
                .notificationId(notification.getNotificationId())
                .userId(userId)
                .fcmTokenId(fcmToken.getFcmTokenId())
                .tokenValue(fcmToken.getValue())
                .build());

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
        smsHistoryId = history.getSmsHistoryId();
        smsRecipientRepository.save(SmsRecipient.builder()
                .smsHistoryId(smsHistoryId)
                .tenantId(tenant.getTenantId())
                .propertyId(property.getPropertyId())
                .propertyName("행복빌라")
                .tenantName("홍길동")
                .roomNumber("101")
                .build());

        jobPublicId = UUID.randomUUID();
        contractJobRepository.save(ContractJob.create(
                jobPublicId,
                userId,
                property.getPropertyId(),
                Instant.now(),
                Instant.now().plusSeconds(3600)));
        activeDocumentId = UUID.randomUUID();
        ContractStoredDocument activeDocument =
                storedDocumentRepository.save(ContractDocumentStateFixture.storingDocument(
                        activeDocumentId,
                        userId,
                        property.getPropertyId(),
                        keyFactory.documentPrefix(userId, jobPublicId.toString(), activeDocumentId.toString())));
        activeDocument.activate(new ContractArtifactReference("key", "version", "checksum"), 0);
        // 승격 대기 중 탈퇴하는 경합 재현: 탈퇴가 이 PROMOTE 행을 중단시켜야 한다.
        contractStorageOutboxAppender.enqueueDraftPromotion(
                activeDocumentId, 1, new ContractArtifactReference("key", "version", "checksum"));
        storingDocumentId = UUID.randomUUID();
        storedDocumentRepository.save(ContractDocumentStateFixture.storingDocument(
                storingDocumentId,
                userId,
                property.getPropertyId(),
                keyFactory.documentPrefix(userId, jobPublicId.toString(), storingDocumentId.toString())));
        // 보관 전(승격 전) workflow 문서: temporary prefix 삭제는 이 경로에서만 수집된다.
        workflowOnlyDocumentId = UUID.randomUUID();
        contractDocumentRepository.save(
                ContractDocument.create(workflowOnlyDocumentId, jobPublicId, userId, property.getPropertyId(), 0));
        // 보관 문서와 같은 id의 workflow 행: purge 대상은 문서 id 기준으로 중복 적재되지 않아야 한다.
        contractDocumentRepository.save(
                ContractDocument.create(activeDocumentId, jobPublicId, userId, property.getPropertyId(), 1));
        // 검수 전 문서의 무료 횟수 예약은 탈퇴가 반환해야 재가입 계정이 남은 횟수를 온전히 이어받는다.
        jdbcTemplate.update("""
                INSERT INTO usage_reservations (user_id, feature, resource_key, unlimited, status, created_at, updated_at)
                VALUES (?, 'CONTRACT_REGISTRATION', ?, FALSE, 'RESERVED', ?, ?)
                """, userId, workflowOnlyDocumentId.toString(), now, now);
        jdbcTemplate.update("""
                INSERT INTO contract_analysis_owners (user_id, has_optional_analysis) VALUES (?, TRUE)
                """, userId);
        jdbcTemplate.update("""
                INSERT INTO contract_analysis_documents (document_public_id, user_id) VALUES (?, ?)
                """, activeDocumentId, userId);
        jdbcTemplate.update("""
                INSERT INTO contract_ocr_analyses
                    (document_public_id, user_id, source_payload_json, result_json, updated_at)
                VALUES (?, ?, '{"phone":"01012345678"}', '{"name":"임차인"}', ?)
                """, activeDocumentId, userId, now);

        // 시드 엔티티의 더티 상태(activate 등)가 이후 lifecycle raw SQL 결과를 flush로 덮어쓰지 않도록
        // 영속성 컨텍스트를 비운다. 운영에서는 탈퇴 트랜잭션에 이런 관리 엔티티가 없다.
        entityManager.flush();
        jdbcTemplate.update(
                "UPDATE contract_documents SET ocr_analysis_requested = TRUE WHERE document_public_id = ?",
                activeDocumentId);
        entityManager.clear();
    }

    @Test
    @DisplayName("탈퇴는 소유 테이블을 정책대로 처리한다(soft delete·보존·물리 삭제·DELETING 전환과 purge 적재)")
    void deleteMeAppliesRetentionPolicyPerTable() {
        seedUserOwnedRows();

        localDeletion.deleteMe(userId);
        // users 행은 더티 체킹으로 마킹되므로 JdbcTemplate 검증 전에 flush한다.
        userRepository.flush();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM contract_analysis_documents WHERE user_id = ?", Long.class, userId))
                .isZero();

        // soft delete 대상: 활성 행이 남지 않아야 한다 (lifecycle raw SQL의 테이블·컬럼 유효성도 함께 잠근다)
        for (String table : new String[] {
            "users",
            "refresh_tokens",
            "phone_verifications",
            "apple_credentials",
            "properties",
            "management_contacts",
            "rooms",
            "room_memos",
            "tenants",
            "alimtalks",
            "payments",
            "expenses",
            "notifications",
            "notification_outbox",
            "user_overdue_reminder_settings",
            "sms_templates",
            "sms_histories",
            "contract_uploads",
            "contract_documents",
            "contract_ocr_analyses",
        }) {
            assertThat(activeCountByUserId(table)).as("%s 활성 잔존", table).isZero();
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT source_payload_json FROM contract_ocr_analyses WHERE document_public_id = ?",
                        String.class,
                        activeDocumentId))
                .isEqualTo("{}");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT result_json FROM contract_ocr_analyses WHERE document_public_id = ?",
                        String.class,
                        activeDocumentId))
                .isNull();
        assertThat(activeCount(
                        "management_contact_properties",
                        "management_contact_id in (select management_contact_id from management_contacts where user_id = "
                                + userId + ")"))
                .as("삭제된 부모 아래 연결을 포함한 관리 연락처 연결 활성 잔존")
                .isZero();
        assertThat(activeCount(
                        "tenant_billing_policies",
                        "tenant_id in (select tenant_id from tenants where user_id = " + userId + ")"))
                .as("청구 정책 활성 잔존")
                .isZero();
        assertThat(activeCount("sms_recipients", "sms_history_id = " + smsHistoryId))
                .as("수신자 스냅샷 활성 잔존")
                .isZero();
        assertThat(activeCount(
                        "expense_exceptions",
                        "recurrence_root_id in (select expense_id from expenses where user_id = " + userId + ")"))
                .as("정기 지출 예외 활성 잔존")
                .isZero();

        // 물리 삭제: FCM 토큰은 행 자체가 없어야 한다
        assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from fcm_tokens where user_id = ?", Integer.class, userId))
                .isZero();

        // 보관 문서: STORING 포함 전부 DELETING 전환, 행 종결은 purge 디스패처 몫이라 아직 활성
        assertThat(activeCount("contract_stored_documents", "user_id = " + userId + " and status = 'DELETING'"))
                .isEqualTo(2);
        // 대기 중이던 승격은 중단되고, 문서마다 purge 작업이 적재된다
        assertThat(activeCount(
                        "contract_storage_outbox",
                        "operation_type = 'PROMOTE_ARTIFACTS' and document_public_id in ('" + activeDocumentId + "', '"
                                + storingDocumentId + "')"))
                .isZero();
        assertThat(activeCount(
                        "contract_storage_outbox",
                        "operation_type = 'PURGE_PREFIX' and document_public_id in ('" + activeDocumentId + "', '"
                                + storingDocumentId + "')"))
                .isEqualTo(2);
        // 승격 전 workflow 문서는 temporary prefix를 대상으로 purge가 적재된다
        String expectedPrefix =
                keyFactory.documentPrefix(userId, jobPublicId.toString(), workflowOnlyDocumentId.toString());
        assertThat(jdbcTemplate.queryForObject(
                        "select payload_json from contract_storage_outbox"
                                + " where operation_type = 'PURGE_PREFIX' and document_public_id = ?"
                                + " and deleted_at is null",
                        String.class,
                        workflowOnlyDocumentId))
                .contains(expectedPrefix);
        // 보관 문서와 workflow 행이 같은 문서를 가리키면 purge는 문서당 1건만 적재된다
        assertThat(activeCount(
                        "contract_storage_outbox",
                        "operation_type = 'PURGE_PREFIX' and document_public_id = '" + activeDocumentId + "'"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("탈퇴는 취소되는 업무의 무료 횟수 예약을 정산한다(제출 전 알림톡·검수 전 문서는 반환, 제출된 알림톡은 소비)")
    void deleteMeSettlesOpenUsageReservationsSoTheBalanceCanBeInherited() {
        seedUserOwnedRows();

        localDeletion.deleteMe(userId);
        userRepository.flush();

        assertThat(jdbcTemplate.queryForList(
                        "SELECT feature || ':' || status FROM usage_reservations WHERE user_id = ? ORDER BY 1",
                        String.class,
                        userId))
                .containsExactly("ALIMTALK:CONSUMED", "ALIMTALK:RELEASED", "CONTRACT_REGISTRATION:RELEASED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM usage_reservations WHERE user_id = ? AND settled_at IS NULL",
                        Integer.class,
                        userId))
                .isZero();
        // 반환분만 잔액으로 돌아오고 예약 수량은 남지 않는다. 원장 행은 재가입 이어받기를 위해 보존한다.
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT alimtalk_remaining, alimtalk_reserved, contract_remaining, contract_reserved"
                                + " FROM usage_allowances WHERE user_id = ?",
                        userId))
                .containsEntry("alimtalk_remaining", 29)
                .containsEntry("alimtalk_reserved", 0)
                .containsEntry("contract_remaining", 5)
                .containsEntry("contract_reserved", 0);
    }

    @Test
    @DisplayName("Apple 탈퇴는 lifecycle soft delete와 credential 물리 삭제를 한 트랜잭션에서 함께 확정한다")
    void deleteAppleUserRemovesCredentialRowWithLifecycleCleanup() {
        User user = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.APPLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        Long appleUserId = user.getUserId();
        refreshTokenRepository.save(RefreshTokenFixture.create(
                appleUserId, "apple-refresh-token", LocalDateTime.now().plusDays(14)));
        appleCredentialRepository.save(AppleCredential.create(appleUserId, "apple-subject", "encrypted-token"));
        entityManager.flush();
        entityManager.clear();

        localDeletion.deleteAppleUser(appleUserId);
        userRepository.flush();

        assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from apple_credentials where user_id = ?", Integer.class, appleUserId))
                .as("credential 행 물리 삭제")
                .isZero();
        for (String table : new String[] {"users", "refresh_tokens"}) {
            assertThat(jdbcTemplate.queryForObject(
                            "select count(*) from " + table + " where user_id = ? and deleted_at is null",
                            Integer.class,
                            appleUserId))
                    .as("%s 활성 잔존", table)
                    .isZero();
        }
    }

    @Test
    @DisplayName("coordinator는 호출자 트랜잭션 참여를 강제해 트랜잭션 밖 호출은 즉시 실패한다")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void coordinatorRequiresCallerTransaction() {
        User detachedUser = UserFixture.builder().userId(999_999L).build();

        assertThatThrownBy(() -> accountDeletionCoordinator.delete(detachedUser))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    @DisplayName("탈퇴 commit은 이유와 삭제 시각을 함께 남기고 오래된 취소 의견도 삭제 표시와 무관하게 보존한다")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void commitsWithdrawalFeedbackAndPreservesAllCancellationFeedback() {
        Long targetUserId = createFeedbackUser();
        LocalDateTime oldTime = LocalDateTime.of(2020, 1, 1, 9, 0);
        for (LocalDateTime deletedAt : new LocalDateTime[] {null, oldTime.plusDays(1)}) {
            jdbcTemplate.update("""
                    INSERT INTO contract_registration_cancel_feedbacks
                        (user_id, reason, reason_detail, created_at, updated_at, deleted_at)
                    VALUES (?, 'OTHER', '오래된 의견 원문', ?, ?, ?)
                    """, targetUserId, oldTime, oldTime, deletedAt);
        }
        List<Map<String, Object>> feedbackBefore = cancellationFeedback(targetUserId);

        try {
            localDeletion.deleteMe(
                    targetUserId, UserWithdrawalFeedback.of(WithdrawalReason.MISSING_FEATURES, "기능이 필요해요"));

            Map<String, Object> stored = jdbcTemplate.queryForMap(
                    "SELECT withdrawal_reason, withdrawal_reason_detail, deleted_at FROM users WHERE user_id = ?",
                    targetUserId);
            assertThat(stored.get("withdrawal_reason")).isEqualTo("MISSING_FEATURES");
            assertThat(stored.get("withdrawal_reason_detail")).isEqualTo("기능이 필요해요");
            assertThat(stored.get("deleted_at")).isNotNull();
            assertThat(cancellationFeedback(targetUserId)).isEqualTo(feedbackBefore);
        } finally {
            cleanupFeedbackUser(targetUserId);
        }
    }

    @Test
    @DisplayName("같은 트랜잭션에서 DB 변경 후 실패하면 이유와 탈퇴 시각이 함께 롤백된다")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void rollsBackWithdrawalFeedbackAndDeletionTogether() {
        Long targetUserId = createFeedbackUser();
        try {
            assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                        localDeletion.deleteMe(
                                targetUserId, UserWithdrawalFeedback.of(WithdrawalReason.TECHNICAL_ISSUES, "오류가 있었어요"));
                        entityManager.flush();
                        // flush로 실제 UPDATE가 실행된 뒤 뒤따르는 DB 업무 실패를 재현한다.
                        throw new IllegalStateException("failure-after-flush");
                    }))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("failure-after-flush");

            Map<String, Object> stored = jdbcTemplate.queryForMap(
                    "SELECT withdrawal_reason, withdrawal_reason_detail, deleted_at FROM users WHERE user_id = ?",
                    targetUserId);
            assertThat(stored.get("withdrawal_reason")).isNull();
            assertThat(stored.get("withdrawal_reason_detail")).isNull();
            assertThat(stored.get("deleted_at")).isNull();
        } finally {
            cleanupFeedbackUser(targetUserId);
        }
    }

    private Long createFeedbackUser() {
        return userRepository
                .saveAndFlush(User.builder()
                        .email(UUID.randomUUID() + "@example.com")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();
    }

    private List<Map<String, Object>> cancellationFeedback(Long targetUserId) {
        return jdbcTemplate.queryForList(
                "SELECT * FROM contract_registration_cancel_feedbacks WHERE user_id = ?"
                        + " ORDER BY contract_registration_cancel_feedback_id",
                targetUserId);
    }

    private void cleanupFeedbackUser(Long targetUserId) {
        jdbcTemplate.update("DELETE FROM contract_registration_cancel_feedbacks WHERE user_id = ?", targetUserId);
        userRepository.deleteById(targetUserId);
    }

    /** 제출 전(READY) 알림톡과 제출된(PENDING) 알림톡의 무료 횟수 예약이다. 탈퇴 뒤에는 공급자 결과·운영자 종결이 닿지 않는다. */
    private void seedOpenUsageReservations(Long tenantId, LocalDateTime now) {
        jdbcTemplate.update("""
                INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining,
                    contract_reserved, created_at, updated_at)
                VALUES (?, 30, 28, 2, 4, 1, ?, ?)
                """, userId, now, now);
        for (String status : List.of("READY", "PENDING")) {
            jdbcTemplate.update("""
                    INSERT INTO alimtalks (
                        user_id, recipient_type, recipient_id, type, trigger_source, billing_month, target_date,
                        amount, created_at, updated_at
                    ) VALUES (?, 'TENANT', ?, 'OVERDUE', 'MANUAL', '2026-02-01', ?, 550000, ?, ?)
                    """, userId, tenantId, status.equals("READY") ? "2026-02-06" : "2026-02-07", now, now);
            Long alimtalkId = jdbcTemplate.queryForObject(
                    "SELECT alimtalk_id FROM alimtalks WHERE user_id = ? AND target_date = ?",
                    Long.class,
                    userId,
                    status.equals("READY") ? "2026-02-06" : "2026-02-07");
            jdbcTemplate.update("""
                    INSERT INTO alimtalk_outbox (alimtalk_id, status, created_at, updated_at) VALUES (?, ?, ?, ?)
                    """, alimtalkId, status, now, now);
            jdbcTemplate.update("""
                    INSERT INTO usage_reservations (user_id, feature, resource_key, unlimited, status, created_at, updated_at)
                    VALUES (?, 'ALIMTALK', ?, FALSE, 'RESERVED', ?, ?)
                    """, userId, Long.toString(alimtalkId), now, now);
        }
    }

    private int activeCountByUserId(String table) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from " + table + " where user_id = ? and deleted_at is null", Integer.class, userId);
        return count == null ? 0 : count;
    }

    private int activeCount(String table, String predicate) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from " + table + " where deleted_at is null and " + predicate, Integer.class);
        return count == null ? 0 : count;
    }

    /** 새 core lifecycle이 추가되면 이 통합 검증에도 자동 참여하도록 실제 구현을 스캔한다. */
    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan(
            basePackages = "com.landy",
            useDefaultFilters = false,
            includeFilters =
                    @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserDataLifecycle.class))
    static class LifecycleConfiguration {}
}
