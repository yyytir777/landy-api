package com.landy.core.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.rental.alimtalk.AlimtalkTemplateFixture;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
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
import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionSyncState;
import com.landy.core.subscription.implementation.SubscriptionAccessReader;
import com.landy.core.subscription.infra.persistence.StoreSubscriptionRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncRequestRepository;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

@org.springframework.test.context.ActiveProfiles({"test", "core-integration-test"})
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "revenuecat.enabled=true",
            "revenuecat.project-id=project-test",
            "revenuecat.api-key=not-a-real-key",
            "revenuecat.pro-entitlement-id=entitlement-test",
            "revenuecat.webhook.authorization=not-a-real-webhook-token",
            "revenuecat.webhook.signing-secret=not-a-real-signing-secret",
            "revenuecat.products[0].environment=PRODUCTION",
            "revenuecat.products[0].revenuecat-product-id=product-test",
            "revenuecat.products[0].store=PLAY_STORE",
            "revenuecat.products[0].store-identifier=landy_pro:monthly",
            "revenuecat.products[0].app-id=app-test",
            "revenuecat.products[0].plan=MONTHLY"
        })
@Transactional
class TenantAlimtalkPersistenceIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 2026-06-05·07-05·08-05·09-05 회차가 모두 지난 시점이라 가장 오래된 미정산은 2026-06이다. */
    private static final Instant TODAY = Instant.parse("2026-09-18T03:00:00Z");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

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
    private PaymentRepository paymentRepository;

    @Autowired
    private AlimtalkTemplateRepository alimtalkTemplateRepository;

    @MockitoBean
    private Clock clock;

    @Autowired
    private TenantAlimtalkUseCase tenantAlimtalkUseCase;

    @MockitoBean
    private AlimtalkGateway alimtalkGateway;

    @Autowired
    private UsageAllowanceManager usageAllowances;

    @Autowired
    private AlimtalkRecorder alimtalkRecorder;

    @Autowired
    private SubscriptionAccessReader subscriptionAccessReader;

    @Autowired
    private RevenueCatProperties revenueCatProperties;

    @Autowired
    private StoreSubscriptionRepository storeSubscriptions;

    @Autowired
    private SubscriptionSyncRequestRepository syncRequests;

    private Long ownerId;
    private Long otherOwnerId;
    private Long tenantId;

    @BeforeEach
    void setUp() {
        willReturn(TODAY).given(clock).instant();
        willReturn(SEOUL).given(clock).getZone();
        given(alimtalkGateway.isConfigured()).willReturn(true);
        AlimtalkTemplateFixture.seedSendable(alimtalkTemplateRepository);
        given(alimtalkGateway.submit(any(), any()))
                .willReturn(new AlimtalkSubmission(AlimtalkStatus.SENT, "m1", "2000"));

        User owner = saveUser();
        ownerId = owner.getUserId();
        // Existing customers retain their original grant after V96.
        entityManager.flush();
        jdbcTemplate.update(
                "INSERT INTO usage_allowances (user_id, alimtalk_remaining, alimtalk_free_limit, alimtalk_reserved, contract_remaining, contract_reserved, created_at, updated_at) VALUES (?, 30, 30, 0, 5, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                ownerId);
        Property property = propertyRepository.save(
                Property.builder().userId(owner.getUserId()).name("서초 빌라").build());
        Room room = roomRepository.save(Room.builder()
                .userId(owner.getUserId())
                .propertyId(property.getPropertyId())
                .name("101")
                .build());
        tenantId = tenantRepository
                .save(Tenant.builder()
                        .userId(owner.getUserId())
                        .propertyId(property.getPropertyId())
                        .roomId(room.getRoomId())
                        .name("홍길동")
                        .phone("010-1234-5678")
                        .rentPrice(1_000_000L)
                        .maintenanceFee(0L)
                        .depositAmount(0L)
                        .paymentDay(5)
                        .startDate(LocalDate.of(2026, 6, 1))
                        .build())
                .getTenantId();

        otherOwnerId = saveUser().getUserId();
    }

    @Test
    void previewFillsBodyAndReturnsRawPhone() {
        AlimtalkPreviewResponse response = preview();
        assertThat(response.type()).hasToString("OVERDUE");
        assertThat(response.sendable()).isTrue();
        assertThat(response.blockedReason()).isNull();
        assertThat(response.billingMonth()).isEqualTo("2026-06");
        assertThat(response.amount()).isEqualTo(4_000_000L);
        assertThat(response.daysOverdue()).isEqualTo(105);
        assertThat(response.phone()).isEqualTo("010-1234-5678");
        assertThat(response.body()).contains("4,000,000", "2026년 6월~9월");
        assertThat(response.coveredInstallments())
                .extracting(AlimtalkPreviewResponse.CoveredInstallment::billingMonth)
                .containsExactly("2026-06", "2026-07", "2026-08", "2026-09");
        assertThat(response.coveredInstallments()).allSatisfy(installment -> {
            assertThat(installment.chargeAmount()).isEqualTo(1_000_000L);
            assertThat(installment.paidAmount()).isZero();
            assertThat(installment.remainingAmount()).isEqualTo(1_000_000L);
        });
        assertThat(response.confirmationToken()).matches("[a-f0-9]{64}");
        assertThat(response.lastSend()).isNull();
    }

    @Test
    void configuredApprovedBodyKeepsTheWholeOutstandingPreviewAndConfirmedSend() {
        String approvedBody = """
                미납 알림

                임대료 미납 안내
                #{세입자명}님,
                납부일이 #{경과일}일 지났습니다. ⏰

                - 세대 정보: #{세대정보}
                - 납부액: 총 #{납부액}원

                본 메시지는 임대인의 요청으로 Landy를 통해 발송되었습니다.

                이미 납부하셨다면 별도 조치하지 않으셔도 됩니다.""";
        jdbcTemplate.update(
                "UPDATE alimtalk_templates SET provider_snapshot = ? WHERE type = ?",
                AlimtalkTemplateFixture.approvedBasicSnapshot("overdue-template", approvedBody),
                "OVERDUE");
        entityManager.clear();

        AlimtalkPreviewResponse response = preview();

        assertThat(response.body())
                .isEqualTo(approvedBody
                        .replace("#{세입자명}", "홍길동")
                        .replace("#{경과일}", "105")
                        .replace("#{세대정보}", "101호")
                        .replace("#{납부액}", "4,000,000"));
        assertThat(response.body()).doesNotContain("#{");
        assertThat(response.amount()).isEqualTo(4_000_000L);
        assertThat(response.coveredInstallments()).hasSize(4);
        assertThat(sendConfirmed(response).amount()).isEqualTo(response.amount());
        org.mockito.Mockito.verify(alimtalkGateway, org.mockito.Mockito.never()).submit(any(), any());
    }

    @Test
    void approvedTextPreviewShowsSubtitleAndRenderedTitleToExistingBodyOnlyClients() {
        jdbcTemplate.update(
                "UPDATE alimtalk_templates SET provider_snapshot = ?, body = ? WHERE type = ?",
                AlimtalkTemplateFixture.approvedTextSnapshot(
                        "overdue-template", "#{세입자명}님, #{납부액}원 안내", "#{세대정보} 청구 안내", "미납 고지"),
                "runtime must not use this legacy body",
                "OVERDUE");
        entityManager.clear();

        AlimtalkPreviewResponse response = preview();

        assertThat(response.title()).isEqualTo("101호 청구 안내");
        assertThat(response.body()).isEqualTo("미납 고지\n\n101호 청구 안내\n홍길동님, 4,000,000원 안내");
        assertThat(response.confirmationToken()).matches("[a-f0-9]{64}");
        assertThat(sendConfirmed(response).amount()).isEqualTo(response.amount());
        org.mockito.Mockito.verify(alimtalkGateway, org.mockito.Mockito.never()).submit(any(), any());
    }

    @ParameterizedTest
    @CsvSource({"NONE,false", "NONE,true", "TEXT,false", "TEXT,true"})
    void approvedPreviewDoesNotRequireLocationOrAnyTemplateVariables(String form, boolean variablesPresent) {
        String content = variablesPresent ? "#{세입자명}님, #{납부액}원을 확인해 주세요." : "납부 내역 확인을 부탁드립니다.";
        String title = variablesPresent ? "#{경과일}일 미납 안내" : "미납 안내";
        String snapshot = form.equals("TEXT")
                ? AlimtalkTemplateFixture.approvedTextSnapshot("overdue-template", content, title, "납부 확인")
                : AlimtalkTemplateFixture.approvedBasicSnapshot("overdue-template", content);
        jdbcTemplate.update(
                "UPDATE alimtalk_templates SET provider_snapshot = ?, body = ? WHERE type = ?",
                snapshot,
                "legacy body must not appear in the preview",
                "OVERDUE");
        entityManager.clear();

        AlimtalkPreviewResponse response = preview();

        String renderedContent = variablesPresent ? "홍길동님, 4,000,000원을 확인해 주세요." : content;
        String renderedTitle = variablesPresent ? "105일 미납 안내" : title;
        assertThat(response.sendable()).isTrue();
        assertThat(response.blockedReason()).isNull();
        assertThat(response.subject()).isNull();
        assertThat(response.title()).isEqualTo(form.equals("TEXT") ? renderedTitle : null);
        assertThat(response.body())
                .isEqualTo(form.equals("TEXT") ? "납부 확인\n\n" + renderedTitle + "\n" + renderedContent : renderedContent)
                .doesNotContain("#{");
        assertThat(response.amount()).isEqualTo(4_000_000L);
        assertThat(response.coveredInstallments()).hasSize(4);
        assertThat(response.confirmationToken()).matches("[a-f0-9]{64}");
        org.mockito.Mockito.verify(alimtalkGateway, org.mockito.Mockito.never()).submit(any(), any());
    }

    @Test
    void previewDueIsBlockedWhenNotDueToday() {
        AlimtalkPreviewResponse response = tenantAlimtalkUseCase.preview(ownerId, tenantId, ExternalAlimtalkType.DUE);
        assertThat(response.type()).hasToString("DUE");
        assertThat(response.sendable()).isFalse();
        assertThat(response.blockedReason()).hasToString("NOT_DUE_TODAY");
        assertThat(response.body()).isNull();
        assertThat(response.phone()).isEqualTo("010-1234-5678");
    }

    @Test
    void sendsOverdueAlimtalkAndRecordsHistory() {
        SendOverdueAlimtalkResponse response = sendOverdue("2026-06");
        assertThat(response.status()).hasToString("READY");
        assertThat(response.billingMonth()).isEqualTo("2026-06");
        assertThat(response.amount()).isEqualTo(4_000_000L);
        // 커밋 전에는 외부 발송 없이 이력과 outbox만 READY로 저장된다.
        List<Alimtalk> history = alimtalkRepository.findAll();
        assertThat(history).singleElement().satisfies(alimtalk -> {
            assertThat(alimtalk.getBillingMonth()).isEqualTo(LocalDate.of(2026, 6, 1));
            assertThat(alimtalk.getTargetDate()).isEqualTo(LocalDate.of(2026, 9, 18));
        });
        assertThat(response.alimtalkId()).isEqualTo(history.getFirst().getAlimtalkId());
        assertThat(alimtalkOutboxRepository.findAll())
                .singleElement()
                .extracting(AlimtalkOutboxEvent::getStatus)
                .isEqualTo(AlimtalkStatus.READY);
    }

    @Test
    void confirmedPreviewEnqueuesTheWholeOutstandingAmount() {
        AlimtalkPreviewResponse confirmed = preview();

        SendOverdueAlimtalkResponse response = sendConfirmed(confirmed);

        assertThat(response.status()).hasToString("READY");
        assertThat(response.amount()).isEqualTo(confirmed.amount());
        assertThat(alimtalkRepository.findAll())
                .singleElement()
                .extracting(Alimtalk::getAmount)
                .isEqualTo(4_000_000L);
        org.mockito.Mockito.verify(alimtalkGateway, org.mockito.Mockito.never()).submit(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment", "recipient", "template", "title", "content", "extra", "actions"})
    void changedPreviewMustBeConfirmedAgainBeforeAnyEnqueue(String change) {
        AlimtalkPreviewResponse confirmed = preview();
        if (change.equals("payment")) {
            paymentRepository.save(Payment.builder()
                    .userId(ownerId)
                    .tenantId(tenantId)
                    .billingMonth(LocalDate.of(2026, 8, 1))
                    .paidAt(LocalDate.of(2026, 9, 18))
                    .amount(200_000L)
                    .rentAmount(200_000L)
                    .maintenanceAmount(0L)
                    .paymentSource(PaymentSource.MANUAL)
                    .build());
        } else if (change.equals("recipient")) {
            ReflectionTestUtils.setField(tenantRepository.findById(tenantId).orElseThrow(), "phone", "010-9876-4321");
        } else if (change.equals("template")) {
            jdbcTemplate.update(
                    "UPDATE alimtalk_templates SET template_id = ?, provider_snapshot = ? WHERE type = ?",
                    "changed-template",
                    AlimtalkTemplateFixture.approvedBasicSnapshot(
                            "changed-template", AlimtalkTemplateFixture.OVERDUE_BODY),
                    "OVERDUE");
        } else if (change.equals("title")) {
            jdbcTemplate.update(
                    "UPDATE alimtalk_templates SET provider_snapshot = ? WHERE type = ?",
                    AlimtalkTemplateFixture.approvedTextSnapshot(
                            "overdue-template", AlimtalkTemplateFixture.OVERDUE_BODY, "확인할 제목", "승인 부제목"),
                    "OVERDUE");
        } else {
            String snapshot = AlimtalkTemplateFixture.approvedBasicSnapshot(
                    "overdue-template", AlimtalkTemplateFixture.OVERDUE_BODY);
            snapshot = switch (change) {
                case "content" ->
                    AlimtalkTemplateFixture.approvedBasicSnapshot(
                            "overdue-template", "변경된 안내: #{세입자명}님, #{납부액}원 미납입니다.");
                case "extra" -> snapshot.replace("\"extra\":null", "\"extra\":\"변경된 부가 안내\"");
                case "actions" ->
                    snapshot.replace(
                            "\"buttons\":[]", "\"buttons\":[{\"buttonName\":\"내역 확인\",\"buttonType\":\"BK\"}]");
                default -> throw new IllegalArgumentException(change);
            };
            jdbcTemplate.update(
                    "UPDATE alimtalk_templates SET provider_snapshot = ? WHERE type = ?", snapshot, "OVERDUE");
        }
        entityManager.flush();
        entityManager.clear();

        assertThat(preview().billingMonth()).isEqualTo(confirmed.billingMonth());
        assertThat(preview().confirmationToken()).isNotEqualTo(confirmed.confirmationToken());
        assertFailure(() -> sendConfirmed(confirmed), ErrorCode.ALIMTALK_NOT_ELIGIBLE);
        assertThat(alimtalkRepository.findAll()).isEmpty();
        assertThat(alimtalkOutboxRepository.findAll()).isEmpty();
        org.mockito.Mockito.verify(alimtalkGateway, org.mockito.Mockito.never()).submit(any(), any());
    }

    @Test
    void changedMonthlyAllocationRequiresConfirmationEvenWhenTotalAndMessageAreUnchanged() {
        Payment payment = paymentRepository.save(Payment.builder()
                .userId(ownerId)
                .tenantId(tenantId)
                .billingMonth(LocalDate.of(2026, 8, 1))
                .paidAt(LocalDate.of(2026, 9, 18))
                .amount(200_000L)
                .rentAmount(200_000L)
                .maintenanceAmount(0L)
                .paymentSource(PaymentSource.MANUAL)
                .build());
        AlimtalkPreviewResponse confirmed = preview();
        payment.update(LocalDate.of(2026, 7, 1), payment.getPaidAt(), payment.getAmount(), PaymentSource.MANUAL);
        entityManager.flush();
        entityManager.clear();

        AlimtalkPreviewResponse changed = preview();
        assertThat(changed.amount()).isEqualTo(confirmed.amount());
        assertThat(changed.body()).isEqualTo(confirmed.body());
        assertThat(changed.coveredInstallments()).isNotEqualTo(confirmed.coveredInstallments());
        assertFailure(() -> sendConfirmed(confirmed), ErrorCode.ALIMTALK_NOT_ELIGIBLE);
        assertThat(alimtalkRepository.findAll()).isEmpty();
        assertThat(alimtalkOutboxRepository.findAll()).isEmpty();
    }

    @Test
    void sendsOverdueEvenWhenDueReminderIsOff() {
        assertThat(tenantRepository.findById(tenantId).orElseThrow().isDueAlimtalkEnabled())
                .isFalse();
        assertThat(sendOverdue("2026-06").status()).hasToString("READY");
        assertThat(alimtalkRepository.findAll()).hasSize(1);
    }

    @Test
    void sendsOverdueOncePerTenantPerDay() {
        sendOverdue("2026-06");
        payOldestInstallment();
        assertFailure(() -> sendOverdue("2026-07"), ErrorCode.ALIMTALK_ALREADY_SENT);
        assertThat(alimtalkRepository.findAll()).hasSize(1);
    }

    @Test
    void previewReportsAlreadySentForAnotherInstallment() {
        sendOverdue("2026-06");
        payOldestInstallment();
        assertThat(preview().sendable()).isFalse();
        assertThat(preview().blockedReason()).hasToString("ALREADY_SENT");
    }

    @Test
    void rejectsSecondSendOnTheSameDay() {
        sendOverdue("2026-06");
        assertFailure(() -> sendOverdue("2026-06"), ErrorCode.ALIMTALK_ALREADY_SENT);
        assertThat(alimtalkRepository.findAll()).hasSize(1);
    }

    @Test
    void previewReportsAlreadySent() {
        sendOverdue("2026-06");
        AlimtalkPreviewResponse response = preview();
        assertThat(response.sendable()).isFalse();
        assertThat(response.blockedReason()).hasToString("ALREADY_SENT");
        assertThat(response.lastSend().type()).hasToString("OVERDUE");
        assertThat(response.lastSend().status()).hasToString("READY");
    }

    @Test
    void rejectsMismatchedBillingMonth() {
        assertFailure(() -> sendOverdue("2026-07"), ErrorCode.ALIMTALK_NOT_ELIGIBLE);
        assertThat(alimtalkRepository.findAll()).isEmpty();
    }

    @Test
    void rejectsWhenGatewayIsNotConfigured() {
        given(alimtalkGateway.isConfigured()).willReturn(false);
        assertFailure(() -> sendOverdue("2026-06"), ErrorCode.ALIMTALK_UNAVAILABLE);
        assertThat(alimtalkRepository.findAll()).isEmpty();
    }

    @Test
    void blockedAccountStopsPreviewAndSend() {
        // 임대인이 알림 설정에서 계정 알림톡만 끈다.
        userRepository.findById(ownerId).orElseThrow().updateNotification(null, null, null, null, false);
        userRepository.flush();
        assertThat(preview().sendable()).isFalse();
        assertThat(preview().blockedReason()).hasToString("USER_DISABLED");
        assertThatThrownBy(() -> sendOverdue("2026-06"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("알림 설정에서 세입자 알림톡이 꺼져 있습니다.")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ALIMTALK_NOT_ELIGIBLE);
        assertThat(alimtalkRepository.findAll()).isEmpty();
    }

    @Test
    void forbidsOtherOwnersTenant() {
        assertFailure(
                () -> tenantAlimtalkUseCase.preview(otherOwnerId, tenantId, ExternalAlimtalkType.OVERDUE),
                ErrorCode.TENANT_FORBIDDEN);
        assertFailure(
                () -> tenantAlimtalkUseCase.sendOverdue(
                        otherOwnerId, tenantId, new SendOverdueAlimtalkCommand(java.time.YearMonth.of(2026, 6))),
                ErrorCode.TENANT_FORBIDDEN);
    }

    private AlimtalkPreviewResponse preview() {
        return tenantAlimtalkUseCase.preview(ownerId, tenantId, ExternalAlimtalkType.OVERDUE);
    }

    @Test
    void previewDoesNotSpendAndCancellationReturnsTheOriginalReservationOnce() {
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(30);
        preview();
        preview();
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(30);
        SendOverdueAlimtalkResponse sent = sendOverdue("2026-06");
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(29);
        assertThat(usageAllowances.read(ownerId).alimtalk().reserved()).isEqualTo(1);
        Long outboxId = alimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(sent.alimtalkId())
                .orElseThrow()
                .getAlimtalkOutboxEventId();
        alimtalkRecorder.cancelReady(outboxId);
        alimtalkRecorder.cancelReady(outboxId);
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(30);
        assertThat(usageAllowances.read(ownerId).alimtalk().reserved()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"SENT,29", "FAILED,30"})
    void acceptedAndRejectedSubmissionsSettleExactlyOnce(AlimtalkStatus status, int remaining) {
        SendOverdueAlimtalkResponse sent = sendOverdue("2026-06");
        Long outboxId = alimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(sent.alimtalkId())
                .orElseThrow()
                .getAlimtalkOutboxEventId();
        assertThat(alimtalkRecorder.markSubmitted(outboxId, java.time.YearMonth.of(2026, 6), 4_000_000L))
                .isTrue();
        AlimtalkSubmission outcome = new AlimtalkSubmission(status, "usage-message", "test");
        alimtalkRecorder.finish(outboxId, outcome);
        alimtalkRecorder.finish(outboxId, outcome);
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(remaining);
        assertThat(usageAllowances.read(ownerId).alimtalk().reserved()).isZero();
    }

    @Test
    void unknownSubmissionKeepsReservationAndLateOrdinaryReplyCannotSpendAgain() {
        SendOverdueAlimtalkResponse sent = sendOverdue("2026-06");
        Long outboxId = alimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(sent.alimtalkId())
                .orElseThrow()
                .getAlimtalkOutboxEventId();
        alimtalkRecorder.markSubmitted(outboxId, java.time.YearMonth.of(2026, 6), 4_000_000L);
        alimtalkRecorder.finish(outboxId, AlimtalkSubmission.unknown());
        alimtalkRecorder.finish(outboxId, new AlimtalkSubmission(AlimtalkStatus.FAILED, null, "late"));
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(29);
        assertThat(usageAllowances.read(ownerId).alimtalk().reserved()).isEqualTo(1);
    }

    @Test
    void exhaustedAllowanceNeverEnqueuesAProviderRequest() {
        usageAllowances.read(ownerId);
        entityManager.flush();
        jdbcTemplate.update("UPDATE usage_allowances SET alimtalk_remaining=0 WHERE user_id=?", ownerId);
        entityManager.clear();
        assertFailure(() -> sendOverdue("2026-06"), ErrorCode.USAGE_ALLOWANCE_EXHAUSTED);
        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(alimtalkOutboxRepository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unverifiedAccountWithoutPriorStoreAccessCanUseItsFreeAllowances(boolean failedSync) {
        assertThat(revenueCatProperties.enabled()).isTrue();
        if (failedSync) {
            SubscriptionSyncRequest request =
                    SubscriptionSyncRequest.pending(ownerId, SubscriptionEnvironment.PRODUCTION, TODAY);
            UUID token = UUID.randomUUID();
            request.claim(token, null, TODAY, Duration.ofMinutes(2));
            request.fail(token, TODAY, "PROVIDER_UNAVAILABLE", TODAY.plusSeconds(60), 8);
            assertThat(request.getState()).isEqualTo(SubscriptionSyncState.RETRY);
            syncRequests.saveAndFlush(request);
        }
        assertThat(subscriptionAccessReader.read(ownerId).effectiveAccess().tier())
                .isEqualTo("UNKNOWN");
        assertThat(subscriptionAccessReader.hasPriorStoreAccessEvidence(ownerId))
                .isFalse();

        usageAllowances.requireCapacity(ownerId, UsageFeature.CONTRACT_REGISTRATION, 5);
        usageAllowances.reserve(
                ownerId, UsageFeature.CONTRACT_REGISTRATION, UUID.randomUUID().toString());
        SendOverdueAlimtalkResponse sent = sendOverdue("2026-06");

        assertThat(sent.alimtalkId()).isNotNull();
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(29);
        assertThat(usageAllowances.read(ownerId).contractRegistration().remaining())
                .isEqualTo(4);
        // 무료 사용을 허용한 것이 원천의 미확인을 검증된 FREE로 바꾸지는 않는다.
        assertThat(subscriptionAccessReader.read(ownerId).effectiveAccess().tier())
                .isEqualTo("UNKNOWN");
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    void staleStoreAccessProtectsTheFreeBalanceUntilVerified() {
        usageAllowances.read(ownerId);
        storeSubscriptions.saveAndFlush(storeAccess(SubscriptionEnvironment.PRODUCTION, TODAY.minusSeconds(1)));
        assertThat(subscriptionAccessReader.read(ownerId).effectiveAccess().tier())
                .isEqualTo("UNKNOWN");
        assertThat(subscriptionAccessReader.hasPriorStoreAccessEvidence(ownerId))
                .isTrue();

        assertFailure(() -> sendOverdue("2026-06"), ErrorCode.SUBSCRIPTION_VERIFICATION_UNAVAILABLE);
        assertFailure(
                () -> usageAllowances.requireCapacity(ownerId, UsageFeature.CONTRACT_REGISTRATION, 1),
                ErrorCode.SUBSCRIPTION_VERIFICATION_UNAVAILABLE);
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(30);
        assertThat(usageAllowances.read(ownerId).contractRegistration().remaining())
                .isEqualTo(5);
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    void unsupportedEnvironmentDoesNotBlockFreeUsage() {
        storeSubscriptions.saveAndFlush(storeAccess(SubscriptionEnvironment.SANDBOX, TODAY.minusSeconds(1)));
        assertThat(subscriptionAccessReader.hasPriorStoreAccessEvidence(ownerId))
                .isFalse();
        SendOverdueAlimtalkResponse sent = sendOverdue("2026-06");
        assertThat(sent.alimtalkId()).isNotNull();
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(29);
    }

    @Test
    void confirmedUnlimitedReservationCanSubmitAfterSubscriptionBecomesUnknown() {
        storeSubscriptions.saveAndFlush(storeAccess(SubscriptionEnvironment.PRODUCTION, TODAY.plusSeconds(60)));
        SendOverdueAlimtalkResponse sent = sendOverdue("2026-06");
        Long outboxId = alimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(sent.alimtalkId())
                .orElseThrow()
                .getAlimtalkOutboxEventId();
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(30);

        willReturn(TODAY.plusSeconds(120)).given(clock).instant();
        assertThat(subscriptionAccessReader.read(ownerId).effectiveAccess().tier())
                .isEqualTo("UNKNOWN");
        assertThat(alimtalkRecorder.markSubmitted(outboxId, java.time.YearMonth.of(2026, 6), 4_000_000L))
                .isTrue();
        assertThat(alimtalkOutboxRepository.findById(outboxId).orElseThrow().getStatus())
                .isEqualTo(AlimtalkStatus.PENDING);
        alimtalkRecorder.finish(outboxId, new AlimtalkSubmission(AlimtalkStatus.SENT, "confirmed-unlimited", "2000"));
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isEqualTo(30);
        assertThat(usageAllowances.read(ownerId).alimtalk().reserved()).isZero();
    }

    private StoreSubscription storeAccess(SubscriptionEnvironment environment, Instant accessEnd) {
        return StoreSubscription.builder()
                .userId(ownerId)
                .environment(environment)
                .revenuecatSubscriptionId(UUID.randomUUID().toString())
                .productId("product-test")
                .productIdentifier("landy_pro:monthly")
                .plan("MONTHLY")
                .store("PLAY_STORE")
                .status("ACTIVE")
                .givesAccess(true)
                .autoRenewalStatus("WILL_RENEW")
                .currentPeriodEnd(accessEnd)
                .accessEnd(accessEnd)
                .fetchedAt(TODAY)
                .appliedGeneration(1)
                .build();
    }

    private SendOverdueAlimtalkResponse sendOverdue(String month) {
        return tenantAlimtalkUseCase.sendOverdue(
                ownerId, tenantId, new SendOverdueAlimtalkCommand(java.time.YearMonth.parse(month)));
    }

    private SendOverdueAlimtalkResponse sendConfirmed(AlimtalkPreviewResponse confirmed) {
        return tenantAlimtalkUseCase.sendOverdue(
                ownerId,
                tenantId,
                new SendOverdueAlimtalkCommand(
                        java.time.YearMonth.parse(confirmed.billingMonth()), confirmed.confirmationToken()));
    }

    private void payOldestInstallment() {
        paymentRepository.save(Payment.builder()
                .userId(ownerId)
                .tenantId(tenantId)
                .billingMonth(LocalDate.of(2026, 6, 1))
                .paidAt(LocalDate.of(2026, 9, 18))
                .amount(1_000_000L)
                .rentAmount(1_000_000L)
                .maintenanceAmount(0L)
                .paymentSource(PaymentSource.MANUAL)
                .build());
    }

    private void assertFailure(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(code);
    }

    @Test
    void rejoiningWithTheSamePhoneContinuesTheWithdrawnAccountsCreditsInsteadOfTheInitialGrant() {
        Long withdrawnId = saveUser("010-2222-3333").getUserId();
        usageAllowances.read(withdrawnId);
        entityManager.flush();
        jdbcTemplate.update(
                "UPDATE usage_allowances SET alimtalk_free_limit=30, alimtalk_remaining=7, contract_remaining=1 WHERE user_id=?",
                withdrawnId);
        jdbcTemplate.update(
                "UPDATE users SET deleted_at=? WHERE user_id=?", LocalDateTime.ofInstant(TODAY, SEOUL), withdrawnId);
        entityManager.clear();

        Long rejoinedId = saveUser("010-2222-3333").getUserId();
        var rejoined = usageAllowances.read(rejoinedId);
        Long otherPhoneId = saveUser("010-4444-5555").getUserId();
        var otherPhone = usageAllowances.read(otherPhoneId);

        assertThat(rejoined.alimtalk().remaining()).isEqualTo(7);
        assertThat(rejoined.contractRegistration().remaining()).isEqualTo(1);
        assertThat(otherPhone.alimtalk().remaining()).isZero();
        assertThat(otherPhone.contractRegistration().remaining()).isEqualTo(5);
        // 탈퇴 계정의 원장은 그대로 남아 늦은 결과를 그 계정 아래에서 정산할 수 있다.
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT alimtalk_remaining FROM usage_allowances WHERE user_id=?", Integer.class, withdrawnId))
                .isEqualTo(7);
    }

    @Test
    void phoneOfAnAccountWithdrawnBeyondThePolicyRetentionIsNotUsedForContinuation() {
        Long withdrawnId = saveUser("010-2222-3333").getUserId();
        usageAllowances.read(withdrawnId);
        entityManager.flush();
        jdbcTemplate.update("UPDATE usage_allowances SET alimtalk_remaining=0 WHERE user_id=?", withdrawnId);
        // 처리방침의 보유 기간(탈퇴일로부터 2년)이 하루 지났지만 아직 수동 파기 전이다.
        jdbcTemplate.update(
                "UPDATE users SET deleted_at=? WHERE user_id=?",
                LocalDateTime.ofInstant(TODAY, SEOUL).minusYears(2).minusDays(1),
                withdrawnId);
        entityManager.clear();

        var rejoined = usageAllowances.read(saveUser("010-2222-3333").getUserId());

        assertThat(rejoined.alimtalk().remaining()).isZero();
        assertThat(rejoined.contractRegistration().remaining()).isEqualTo(5);
    }

    @Test
    void rejoinedAccountNeverRefillsTheWithdrawnAccountsContractBalance() {
        Long withdrawnId = saveUser("010-2222-3333").getUserId();
        usageAllowances.read(withdrawnId);
        entityManager.flush();
        jdbcTemplate.update("UPDATE usage_allowances SET contract_remaining=0 WHERE user_id=?", withdrawnId);
        jdbcTemplate.update(
                "UPDATE users SET deleted_at=? WHERE user_id=?", LocalDateTime.ofInstant(TODAY, SEOUL), withdrawnId);
        entityManager.clear();

        var rejoined = usageAllowances.read(saveUser("010-2222-3333").getUserId());

        // 재가입으로 소진된 무료 횟수를 다시 지급하지 않는다.
        assertThat(rejoined.contractRegistration().remaining()).isZero();
        assertThat(rejoined.alimtalk().remaining()).isZero();
    }

    @Test
    void newCustomerCanPreviewButCannotSendWithoutProAndNeverReceivesMonthlyRefills() {
        jdbcTemplate.update("DELETE FROM usage_allowances WHERE user_id=?", ownerId);
        entityManager.clear();
        var initial = usageAllowances.read(ownerId);
        assertThat(initial.alimtalk().remaining()).isZero();
        assertThat(initial.alimtalk().freeLimit()).isZero();
        assertThat(initial.contractRegistration().remaining()).isEqualTo(5);
        assertThat(initial.contractRegistration().monthlyGrant()).isZero();
        assertThat(initial.contractRegistration().nextRefillAt()).isNull();
        assertThat(tenantAlimtalkUseCase
                        .preview(ownerId, tenantId, ExternalAlimtalkType.OVERDUE)
                        .sendable())
                .isTrue();
        assertFailure(() -> sendOverdue("2026-06"), ErrorCode.USAGE_ALLOWANCE_EXHAUSTED);
        usageAllowances.reserve(ownerId, UsageFeature.CONTRACT_REGISTRATION, "one-time-contract");
        usageAllowances.settle(ownerId, UsageFeature.CONTRACT_REGISTRATION, "one-time-contract", true);
        willReturn(TODAY.plus(Duration.ofDays(400))).given(clock).instant();
        assertThat(usageAllowances.read(ownerId).contractRegistration().remaining())
                .isEqualTo(4);
        assertThat(usageAllowances.read(ownerId).alimtalk().remaining()).isZero();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    private User saveUser() {
        return userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
    }

    private User saveUser(String phone) {
        return userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .phone(phone)
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
    }
}
