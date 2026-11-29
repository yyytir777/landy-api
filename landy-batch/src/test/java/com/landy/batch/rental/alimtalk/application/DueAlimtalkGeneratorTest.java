package com.landy.batch.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkCandidate;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.core.rental.alimtalk.AlimtalkTemplateFixture;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkOutboxEventRepository;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkRepository;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkTemplateRepository;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

@SpringBootTest(
        classes = DueAlimtalkIntegrationConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:DueAlimtalkGeneratorTest;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false"
        })
@Transactional
class DueAlimtalkGeneratorTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 5);

    @Autowired
    private DueAlimtalkGenerator dueAlimtalkGenerator;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private AlimtalkRepository alimtalkRepository;

    @Autowired
    private AlimtalkOutboxEventRepository alimtalkOutboxRepository;

    @Autowired
    private AlimtalkTemplateRepository alimtalkTemplateRepository;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private AlimtalkGateway alimtalkGateway;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private Long userId;
    private Long propertyId;

    @BeforeEach
    void setUp() {
        // 배치가 실제로 도는 시각(08:20 KST)에 맞춘다. 마감(08:55)을 넘긴 시각이면 발송 자체가 멈춘다.
        willReturn(Instant.parse("2026-09-04T23:20:00Z")).given(clock).instant();
        willReturn(ZoneId.of("Asia/Seoul")).given(clock).getZone();
        given(alimtalkGateway.isConfigured()).willReturn(true);
        AlimtalkTemplateFixture.seedSendable(alimtalkTemplateRepository);

        User owner = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = owner.getUserId();
        jdbcTemplate.update(
                "INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining, contract_reserved, created_at, updated_at) VALUES (?, 30, 30, 0, 5, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                userId);
        propertyId = propertyRepository
                .save(Property.builder().userId(userId).name("서초 빌라").build())
                .getPropertyId();
    }

    @Test
    @DisplayName("설정을 켠 세입자의 READY outbox만 저장하고 외부 발송은 하지 않는다")
    void createsOnlyForEnabledTenantsWithoutSubmitting() {
        Tenant enabled = saveTenant("101", 1_000_000L, 0L, true);
        saveTenant("102", 1_000_000L, 0L, false);

        long created = createForUser(userId, TARGET_DATE).created();

        assertThat(created).isEqualTo(1);
        assertThat(alimtalkRepository.findAll()).singleElement().satisfies(alimtalk -> {
            assertThat(alimtalk.getRecipientId()).isEqualTo(enabled.getTenantId());
            assertThat(alimtalk.getType()).isEqualTo(AlimtalkType.DUE);
            assertThat(alimtalk.getTargetDate()).isEqualTo(TARGET_DATE);
            assertThat(YearMonth.from(alimtalk.getBillingMonth())).isEqualTo(YearMonth.of(2026, 9));
        });
        assertThat(alimtalkOutboxRepository.findAll())
                .singleElement()
                .extracting(AlimtalkOutboxEvent::getStatus)
                .isEqualTo(AlimtalkStatus.READY);
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("임대료 없이 관리비만 있는 계약도 생성한다")
    void createsForMaintenanceOnlyContract() {
        saveTenant("101", 0L, 120_000L, true);

        long created = createForUser(userId, TARGET_DATE).created();

        assertThat(created).isEqualTo(1);
        assertThat(alimtalkRepository.findAll())
                .singleElement()
                .extracting(Alimtalk::getAmount)
                .isEqualTo(120_000L);
    }

    @Test
    @DisplayName("회차 청구액이 0원이면 생성하지 않는다")
    void skipsZeroChargeInstallment() {
        saveTenant("101", 0L, 0L, true);

        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        assertThat(alimtalkRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("오늘이 납부일이 아니면 생성하지 않는다")
    void skipsWhenNotDueToday() {
        saveTenant("101", 1_000_000L, 0L, true);
        willReturn(Instant.parse("2026-09-05T23:20:00Z")).given(clock).instant();

        assertThat(createForUser(userId, LocalDate.of(2026, 9, 6)).created()).isZero();
        assertThat(alimtalkRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("지난 날짜로 다시 기동되면 아무것도 생성하지 않는다")
    void staleTargetDateCreatesNothing() {
        saveTenant("101", 1_000_000L, 0L, true);

        assertThat(createForUser(userId, LocalDate.of(2026, 8, 5)).created()).isZero();
        assertThat(alimtalkRepository.findAll()).isEmpty();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("마감 시각을 넘기면 대상이 있어도 생성하지 않는다")
    void stopsAfterDeadline() {
        saveTenant("101", 1_000_000L, 0L, true);
        // 09:10 KST: 배치 worker가 1개라 여기서 끊지 않으면 09:00 임대인 푸시 Job이 통째로 막힌다.
        willReturn(Instant.parse("2026-09-05T00:10:00Z")).given(clock).instant();

        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        assertThat(alimtalkRepository.findAll()).isEmpty();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("임대인이 계정 알림톡을 끄면 그 세입자에게 아무것도 생성하지 않는다")
    void blockedAccountCreatesNothing() {
        saveTenant("101", 1_000_000L, 0L, true);
        User owner = userRepository.findById(userId).orElseThrow();
        // 임대인이 알림 설정에서 계정 알림톡만 끈다.
        owner.updateNotification(null, null, null, null, false);
        userRepository.flush();

        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        assertThat(alimtalkRepository.findAll()).isEmpty();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("자격 증명이 없으면 아무것도 생성하지 않는다")
    void doesNothingWhenGatewayIsNotConfigured() {
        given(alimtalkGateway.isConfigured()).willReturn(false);
        saveTenant("101", 1_000_000L, 0L, true);

        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        assertThat(alimtalkRepository.findAll()).isEmpty();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("processor 이후 임차인 알림톡을 꺼도 저장은 하고, 제외는 발송 단계가 맡는다")
    void doesNotRecheckTenantOptOutWhenSaving() {
        Tenant tenant = saveTenant("101", 1_000_000L, 0L, true);
        var prepared = dueAlimtalkGenerator.prepareForUser(userId, TARGET_DATE);
        assertThat(prepared.candidates())
                .extracting(DueAlimtalkCandidate::tenantId)
                .containsExactly(tenant.getTenantId());
        tenant.updateDueAlimtalkEnabled(false);
        tenantRepository.flush();

        var result = dueAlimtalkGenerator.createPrepared(prepared);

        // 저장 직전에 설정을 다시 읽지 않는다. 같은 판정을 제출 직전에 한 번 더 하므로 중복이고,
        // 자격을 잃은 건은 발송 Step이 INELIGIBLE로 제외한다(DueAlimtalkGenerationDispatchIntegrationTest).
        assertThat(result.created()).isEqualTo(1);
        assertThat(alimtalkRepository.findAll()).hasSize(1);
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("processor 이후 계정 알림톡을 끄면 준비된 후보도 저장하지 않는다")
    void rechecksAccountOptOutAfterPreparation() {
        saveTenant("101", 1_000_000L, 0L, true);
        var prepared = dueAlimtalkGenerator.prepareForUser(userId, TARGET_DATE);
        User user = userRepository.findById(userId).orElseThrow();
        // 임대인이 알림 설정에서 계정 알림톡만 끈다.
        user.updateNotification(null, null, null, null, false);
        userRepository.flush();

        assertThat(dueAlimtalkGenerator.createPrepared(prepared).skipped()).isEqualTo(1);
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("processor 이후 마감에 도달하면 준비된 후보도 저장하지 않는다")
    void rechecksDeadlineAfterPreparation() {
        saveTenant("101", 1_000_000L, 0L, true);
        var prepared = dueAlimtalkGenerator.prepareForUser(userId, TARGET_DATE);
        willReturn(Instant.parse("2026-09-05T00:10:00Z")).given(clock).instant();

        // 마감은 사용자 단위로 한 번 확인한다. 넘긴 뒤에는 이력만 쌓이지 않도록 후보 전체를 건너뛴다.
        assertThat(dueAlimtalkGenerator.createPrepared(prepared).skipped()).isEqualTo(1);
        assertThat(alimtalkRepository.findAll()).isEmpty();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("processor 이후 완납해도 저장은 하고, 제출 전 재조립이 발송을 막는다")
    void doesNotRecheckPaymentWhenSaving() {
        Tenant tenant = saveTenant("101", 1_000_000L, 0L, true);
        var prepared = dueAlimtalkGenerator.prepareForUser(userId, TARGET_DATE);
        paymentRepository.saveAndFlush(Payment.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .billingMonth(TARGET_DATE.withDayOfMonth(1))
                .paidAt(TARGET_DATE)
                .amount(1_000_000L)
                .rentAmount(1_000_000L)
                .maintenanceAmount(0L)
                .paymentSource(PaymentSource.MANUAL)
                .build());

        // 이력은 남지만 제출은 하지 않는다. 발송 Step이 금액을 다시 계산해 정상 제외로 처리한다
        // (DueAlimtalkGenerationDispatchIntegrationTest.rechecksPaymentBeforeDispatch).
        assertThat(dueAlimtalkGenerator.createPrepared(prepared).created()).isEqualTo(1);
        assertThat(alimtalkRepository.findAll()).hasSize(1);
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    private Tenant saveTenant(String roomName, long rentPrice, long maintenanceFee, boolean dueAlimtalkEnabled) {
        Room room = roomRepository.save(Room.builder()
                .userId(userId)
                .propertyId(propertyId)
                .name(roomName)
                .build());
        Tenant tenant = Tenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(room.getRoomId())
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .depositAmount(0L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build();
        tenant.updateDueAlimtalkEnabled(dueAlimtalkEnabled);
        return tenantRepository.save(tenant);
    }

    /** 준비와 저장을 이어 부르는 테스트 편의 메서드다. 프로덕션에서는 Step이 두 단계를 나눠 호출한다. */
    private DueAlimtalkGenerationResult createForUser(Long userId, LocalDate targetDate) {
        return dueAlimtalkGenerator.createPrepared(dueAlimtalkGenerator.prepareForUser(userId, targetDate));
    }
}
