package com.landy.batch.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.json.JsonMapper;

import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.implementation.DailyNotificationAppender;
import com.landy.batch.notification.implementation.DailyNotificationReader;
import com.landy.batch.notification.implementation.policy.BillingNotificationDecision;
import com.landy.batch.notification.implementation.policy.BillingNotificationPolicy;
import com.landy.batch.notification.infra.batch.persistence.DailyNotificationHistoryRepository;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.fixture.NotificationFixture;
import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class DailyNotificationGeneratorPolicyTest {

    private static int createNotifications(DailyNotificationGenerator generator, Long userId, LocalDate date) {
        return generator.createPrepared(generator.prepareForUser(userId, date));
    }

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private TenantBillingPolicyRepository tenantBillingPolicyRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private DailyNotificationHistoryRepository dailyNotificationHistoryRepository;

    @Mock
    private NotificationOutboxEventRepository notificationOutboxRepository;

    @Mock
    private FcmTokenRepository fcmTokenRepository;

    @Mock(strictness = Mock.Strictness.LENIENT)
    private ActiveRoomNameReader activeRoomNameReader;

    @Captor
    private ArgumentCaptor<Notification> notificationCaptor;

    @Captor
    private ArgumentCaptor<List<NotificationOutboxEvent>> outboxesCaptor;

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-05-05T00:00:00Z"), ZoneId.of("Asia/Seoul"));

    @BeforeEach
    void resolveDefaultRoomName() {
        given(activeRoomNameReader.readExisting(any())).willReturn(Map.of(1L, "101"));
    }

    @Test
    void parkingWithoutVehicleUsesTenantNotificationAndRoomParkingDoesNotDuplicate() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant parking = TenantFixture.builder()
                .tenantId(10L)
                .roomId(1L)
                .name("김주차")
                .contractType(ContractType.PARKING)
                .startDate(LocalDate.of(2026, 5, 1))
                .paymentDay(5)
                .build();
        givenCandidates(parking);
        givenActiveUser(user(true, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", 100L);
            return notification;
        });
        DailyNotificationGenerator generator = dailyNotificationGenerator();
        given(activeRoomNameReader.readExisting(any())).willReturn(Map.of(1L, "주차"));
        assertThat(createNotifications(generator, 1L, today)).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTenantId()).isEqualTo(10L);
        assertThat(notificationCaptor.getValue().getContent())
                .contains("주차 김주차님")
                .doesNotContain("주차호");
    }

    @Test
    void roomWithParkingUsesOneExistingRentNotification() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant tenant = tenant(10L, 1L, 5);
        tenant.updateParking(true, null, false);
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", 100L);
            return notification;
        });
        assertThat(createNotifications(dailyNotificationGenerator(), 1L, today)).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getContent())
                .contains("101호 홍길동님")
                .doesNotContain("주차비");
    }

    @Test
    void createScheduledNotificationsCreatesDueNotificationAndOutboxOnPaymentDay() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant tenant = tenant(10L, 1L, 5);
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", 100L);
            return notification;
        });
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L))
                .willReturn(List.of(fcmToken(201L, "token-1"), fcmToken(202L, "token-2")));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        Notification notification = notificationCaptor.getValue();
        assertThat(notification.getUserId()).isEqualTo(1L);
        assertThat(notification.getTenantId()).isEqualTo(10L);
        assertThat(notification.getType()).isEqualTo(NotificationType.DUE);
        assertThat(notification.getTargetDate()).isEqualTo(today);
        assertThat(notification.getDaysAfterDueDate()).isZero();
        assertThat(notification.getTitle()).isEqualTo("납부일 알림");

        verify(notificationOutboxRepository).saveAll(outboxesCaptor.capture());
        List<NotificationOutboxEvent> outboxes = outboxesCaptor.getValue();
        assertThat(outboxes).hasSize(2);
        assertThat(outboxes)
                .extracting(NotificationOutboxEvent::getNotificationId)
                .containsExactly(100L, 100L);
        assertThat(outboxes).extracting(NotificationOutboxEvent::getUserId).containsExactly(1L, 1L);
        assertThat(outboxes).extracting(NotificationOutboxEvent::getFcmTokenId).containsExactly(201L, 202L);
        assertThat(outboxes).extracting(NotificationOutboxEvent::getTokenValue).containsExactly("token-1", "token-2");
        assertThat(outboxes).extracting(NotificationOutboxEvent::getPayloadJson).containsOnlyNulls();
        verify(tenantBillingPolicyRepository, times(1))
                .findAllByTenantIdInAndDeletedAtIsNull(List.of(tenant.getTenantId()));
        verify(paymentRepository, times(1))
                .findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(tenant.getTenantId()));
        verify(dailyNotificationHistoryRepository, times(1))
                .findAllByTenantIdInAndTypeInAndTargetDateIn(
                        eq(List.of(tenant.getTenantId())),
                        eq(List.of(
                                NotificationType.DUE,
                                NotificationType.CONTRACT_EXPIRING,
                                NotificationType.CONTRACT_STARTING)),
                        argThat(targetDates -> targetDates.size() == 2
                                && targetDates.containsAll(List.of(today, tenant.getStartDate()))));
        verify(dailyNotificationHistoryRepository, times(1))
                .findOverdueTenantIdsGeneratedOn(List.of(tenant.getTenantId()), today);
        verify(fcmTokenRepository, times(1)).findAllByUserIdAndDeletedAtIsNull(1L);
    }

    @Test
    void createScheduledNotificationsKeepsEveryInAppNotificationAndAggregatesPushPerToken() throws Exception {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant firstTenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .roomId(1L)
                .name("홍길동")
                .rentPrice(500_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        Tenant secondTenant = TenantFixture.builder()
                .tenantId(11L)
                .userId(1L)
                .roomId(2L)
                .name("김길동")
                .rentPrice(600_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        List<Long> tenantIds = List.of(10L, 11L);
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(firstTenant, secondTenant));
        givenActiveUser(user(true, false));
        given(activeRoomNameReader.readExisting(List.of(1L, 2L))).willReturn(Map.of(1L, "101", 2L, "102"));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds))
                .willReturn(List.of(
                        billingPolicy(firstTenant, YearMonth.of(2026, 1)),
                        billingPolicy(secondTenant, YearMonth.of(2026, 1))));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, tenantIds))
                .willReturn(List.of());
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L))
                .willReturn(List.of(fcmToken(201L, "token-1"), fcmToken(202L, "token-2")));
        AtomicLong notificationId = new AtomicLong(100L);
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", notificationId.getAndIncrement());
            return notification;
        });
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(2);
        verify(tenantBillingPolicyRepository, times(1)).findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        verify(paymentRepository, times(1)).findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, tenantIds);
        verify(dailyNotificationHistoryRepository, times(1))
                .findAllByTenantIdInAndTypeInAndTargetDateIn(
                        eq(tenantIds),
                        eq(List.of(
                                NotificationType.DUE,
                                NotificationType.CONTRACT_EXPIRING,
                                NotificationType.CONTRACT_STARTING)),
                        argThat(targetDates -> targetDates.size() == 2
                                && targetDates.containsAll(List.of(today, firstTenant.getStartDate()))));
        verify(dailyNotificationHistoryRepository, times(1)).findOverdueTenantIdsGeneratedOn(tenantIds, today);
        verify(fcmTokenRepository, times(1)).findAllByUserIdAndDeletedAtIsNull(1L);
        verify(notificationOutboxRepository).saveAll(outboxesCaptor.capture());
        List<NotificationOutboxEvent> outboxes = outboxesCaptor.getValue();
        assertThat(outboxes)
                .hasSize(2)
                .extracting(NotificationOutboxEvent::getTokenValue)
                .containsExactly("token-1", "token-2");
        assertThat(outboxes)
                .extracting(NotificationOutboxEvent::getNotificationId)
                .containsExactly(101L, 101L);
        assertThat(outboxes)
                .extracting(NotificationOutboxEvent::getPayloadJson)
                .containsOnly(outboxes.getFirst().getPayloadJson());
        PushContent payload =
                JsonMapper.builder().build().readValue(outboxes.getFirst().getPayloadJson(), PushContent.class);
        assertThat(payload.title()).isEqualTo("새 알림이 2건 있어요");
        assertThat(payload.body()).isEqualTo("납부일 2건을 확인해 주세요.");
        assertThat(payload.data())
                .containsEntry("type", "DUE")
                .containsEntry("notificationId", "101")
                .containsEntry("tenantId", "11")
                .containsEntry("aggregated", "true")
                .containsEntry("notificationCount", "2");
    }

    @Test
    void aggregatedScheduledPushUsesOverdueAsTheRepresentative() throws Exception {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant overdueTenant = tenant(11L, 1L, 4);
        Tenant dueTenant = tenant(10L, 1L, 5);
        List<Long> tenantIds = List.of(11L, 10L);
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(overdueTenant, dueTenant));
        givenActiveUser(user(true, true));
        given(activeRoomNameReader.readExisting(List.of(1L, 1L))).willReturn(Map.of(1L, "101"));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds))
                .willReturn(List.of(
                        billingPolicy(overdueTenant, YearMonth.of(2026, 5)),
                        billingPolicy(dueTenant, YearMonth.of(2026, 5))));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, tenantIds))
                .willReturn(List.of());
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.of(fcmToken(201L, "token-1")));
        AtomicLong notificationId = new AtomicLong(100L);
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", notificationId.getAndIncrement());
            return notification;
        });
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(2);
        verify(notificationOutboxRepository).saveAll(outboxesCaptor.capture());
        NotificationOutboxEvent outbox = outboxesCaptor.getValue().getFirst();
        assertThat(outbox.getNotificationId()).isEqualTo(100L);
        PushContent payload = JsonMapper.builder().build().readValue(outbox.getPayloadJson(), PushContent.class);
        assertThat(payload.body()).isEqualTo("납부일 1건 · 미납 1건을 확인해 주세요.");
        assertThat(payload.data())
                .containsEntry("type", "OVERDUE")
                .containsEntry("notificationId", "100")
                .containsEntry("tenantId", "11")
                .containsEntry("targetDate", "2026-05-04")
                .containsEntry("daysAfterDueDate", "1");
    }

    @Test
    void createScheduledNotificationsCreatesOverdueNotificationOnDayAfterPaymentDay() {
        LocalDate today = LocalDate.of(2026, 5, 6);
        LocalDate targetDate = LocalDate.of(2026, 5, 5);
        Tenant tenant = tenant(10L, 1L, 5);
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", 101L);
            return notification;
        });
        // FCM 토큰이 없어도 인앱 알림은 남기고 outbox만 만들지 않는다.
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.of());
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        Notification notification = notificationCaptor.getValue();
        assertThat(notification.getType()).isEqualTo(NotificationType.OVERDUE);
        assertThat(notification.getTargetDate()).isEqualTo(targetDate);
        assertThat(notification.getDaysAfterDueDate()).isEqualTo(1);
        assertThat(notification.getTitle()).isEqualTo("미납 알림");
        assertThat(notification.getContent()).isEqualTo("101호 홍길동님의 임대료가 미납이에요.");
        verify(notificationOutboxRepository, never()).saveAll(any());
    }

    @Test
    void createScheduledNotificationsUsesOldestOutstandingBillingMonth() {
        LocalDate today = LocalDate.of(2026, 5, 10);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .name("홍길동")
                .rentPrice(500_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 4, 1))
                .build();
        givenCandidates(tenant);
        givenActiveUser(user(false, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository, times(1)).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getType()).isEqualTo(NotificationType.OVERDUE);
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(LocalDate.of(2026, 4, 5));
        assertThat(notificationCaptor.getValue().getDaysAfterDueDate()).isEqualTo(35);
    }

    @Test
    void createScheduledNotificationsCreatesDailyOverdueForPartialPaymentAndLogsPreparation(CapturedOutput output) {
        LocalDate today = LocalDate.of(2026, 5, 10);
        Tenant partialTenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .roomId(1L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 5, 1))
                .build();
        Tenant settledTenant = TenantFixture.builder()
                .tenantId(11L)
                .userId(1L)
                .roomId(2L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 5, 1))
                .build();
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(partialTenant, settledTenant));
        givenActiveUser(user(false, true));
        given(activeRoomNameReader.readExisting(List.of(1L, 2L))).willReturn(Map.of(1L, "101", 2L, "102"));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L, 11L)))
                .willReturn(List.of(
                        billingPolicy(partialTenant, YearMonth.of(2026, 5)),
                        billingPolicy(settledTenant, YearMonth.of(2026, 5))));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L, 11L)))
                .willReturn(List.of(
                        PaymentFixture.builder()
                                .tenantId(10L)
                                .userId(1L)
                                .billingMonth(LocalDate.of(2026, 5, 1))
                                .paidAt(LocalDate.of(2026, 5, 6))
                                .amount(100_000L)
                                .build(),
                        PaymentFixture.builder()
                                .tenantId(11L)
                                .userId(1L)
                                .billingMonth(LocalDate.of(2026, 5, 1))
                                .paidAt(LocalDate.of(2026, 5, 5))
                                .amount(500_000L)
                                .build()));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        assertThat(output)
                .contains(
                        "[DailyOverdueNotificationPreparation] date=2026-05-10, userId=1, tenantCount=2, eligible=1, prepared=1, alreadyGenerated=0");
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTenantId()).isEqualTo(10L);
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(LocalDate.of(2026, 5, 5));
        assertThat(notificationCaptor.getValue().getDaysAfterDueDate()).isEqualTo(5);
        InOrder inOrder =
                org.mockito.Mockito.inOrder(activeRoomNameReader, tenantBillingPolicyRepository, paymentRepository);
        inOrder.verify(activeRoomNameReader).readExisting(List.of(1L, 2L));
        inOrder.verify(tenantBillingPolicyRepository).findAllByTenantIdInAndDeletedAtIsNull(List.of(10L, 11L));
        inOrder.verify(paymentRepository).findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L, 11L));
    }

    @Test
    void createScheduledNotificationsHandlesOverdueReminderAcrossMonthBoundary() {
        LocalDate targetDate = LocalDate.of(2026, 1, 31);
        LocalDate today = LocalDate.of(2026, 2, 2);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .name("홍길동")
                .rentPrice(500_000L)
                .paymentDay(31)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.of());
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(targetDate);
        assertThat(notificationCaptor.getValue().getDaysAfterDueDate()).isEqualTo(2);
    }

    @Test
    void createScheduledNotificationsSkipsLaterReminderAfterFullPayment() {
        LocalDate targetDate = LocalDate.of(2026, 5, 5);
        LocalDate today = LocalDate.of(2026, 5, 8);
        Tenant tenant = tenant(10L, 1L, 5);
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(List.of(PaymentFixture.builder()
                        .tenantId(10L)
                        .userId(1L)
                        .billingMonth(LocalDate.of(2026, 5, 1))
                        .paidAt(today.minusDays(1))
                        .amount(500_000L)
                        .build()));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isZero();
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void createScheduledNotificationsTreatsSoftDeletedDueAsGenerated() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant tenant = tenant(10L, 1L, 5);
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        Notification deletedDue = NotificationFixture.builder()
                .tenantId(tenant.getTenantId())
                .userId(1L)
                .type(NotificationType.DUE)
                .targetDate(today)
                .daysAfterDueDate(0)
                .build();
        deletedDue.markDeleted(LocalDateTime.of(2026, 5, 5, 9, 5));
        given(dailyNotificationHistoryRepository.findAllByTenantIdInAndTypeInAndTargetDateIn(
                        eq(List.of(tenant.getTenantId())),
                        eq(List.of(
                                NotificationType.DUE,
                                NotificationType.CONTRACT_EXPIRING,
                                NotificationType.CONTRACT_STARTING)),
                        any()))
                .willReturn(List.of(deletedDue));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isZero();
        verify(notificationRepository, never()).save(any());
        verify(notificationOutboxRepository, never()).saveAll(any());
    }

    @Test
    void createScheduledNotificationsCountsDeletedDailyKeyAsAlreadyGenerated(CapturedOutput output) {
        LocalDate today = LocalDate.of(2026, 5, 6);
        Tenant tenant = tenant(10L, 1L, 5);
        givenCandidates(tenant);
        givenActiveUser(user(true, true));
        given(dailyNotificationHistoryRepository.findOverdueTenantIdsGeneratedOn(List.of(tenant.getTenantId()), today))
                .willReturn(List.of(tenant.getTenantId()));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isZero();
        assertThat(output)
                .contains(
                        "[DailyOverdueNotificationPreparation] date=2026-05-06, userId=1, tenantCount=1, eligible=1, prepared=0, alreadyGenerated=1");
        verify(notificationRepository, never()).save(any());
        verify(dailyNotificationHistoryRepository, times(1))
                .findOverdueTenantIdsGeneratedOn(List.of(tenant.getTenantId()), today);
    }

    @Test
    void createScheduledNotificationsCreatesContractExpiryWhenOnlyThatUserSettingIsEnabled() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .roomId(1L)
                .name("홍길동")
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(today.plusMonths(3))
                .build();
        givenCandidates(tenant);
        givenActiveUser(UserFixture.builder()
                .userId(1L)
                .notifyDue(false)
                .notifyOverdue(false)
                .notifyContractExpiry(true)
                .build());
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getType()).isEqualTo(NotificationType.CONTRACT_EXPIRING);
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(today.plusMonths(3));
        verify(tenantBillingPolicyRepository, never()).findAllByTenantIdInAndDeletedAtIsNull(any());
        verify(paymentRepository, never()).findAllByUserIdAndTenantIdInAndDeletedAtIsNull(any(), any());
    }

    @Test
    void createScheduledNotificationsSkipsContractExpiryWhenThatUserSettingIsDisabled() {
        LocalDate today = LocalDate.of(2026, 5, 8);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .roomId(1L)
                .name("홍길동")
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(today.plusMonths(3))
                .build();
        givenCandidates(tenant);
        givenActiveUser(UserFixture.builder()
                .userId(1L)
                .notifyDue(true)
                .notifyOverdue(false)
                .notifyContractExpiry(false)
                .build());
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isZero();
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void createScheduledNotificationsSkipsDueNotificationWhenUserDisabledDueAlarm() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant tenant = tenant(10L, 1L, 5);
        givenCandidates(tenant);
        givenActiveUser(user(false, true));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isZero();
        verify(notificationRepository, never()).save(any());
        verify(notificationOutboxRepository, never()).saveAll(any());
    }

    @Test
    void createScheduledNotificationsSkipsAllTenantQueriesWhenUserDisabledEverySchedule() {
        User user = UserFixture.builder()
                .userId(1L)
                .notifyDue(false)
                .notifyOverdue(false)
                .notifyContractExpiry(false)
                .build();
        givenActiveUser(user);
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, LocalDate.of(2026, 5, 8));

        assertThat(createdCount).isZero();
        verify(tenantRepository, never()).findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(any());
        verify(tenantBillingPolicyRepository, never()).findAllByTenantIdInAndDeletedAtIsNull(any());
        verify(paymentRepository, never()).findAllByUserIdAndTenantIdInAndDeletedAtIsNull(any(), any());
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void createScheduledNotificationsSkipsBulkQueriesWhenNoTenantEnabledNotifications() {
        User activeUser = user(true, true);
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(activeUser));
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of());
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, LocalDate.of(2026, 5, 5));

        assertThat(createdCount).isZero();
        verify(activeRoomNameReader, never()).readExisting(any());
        verify(dailyNotificationHistoryRepository, never()).findOverdueTenantIdsGeneratedOn(any(), any());
    }

    @Test
    void createScheduledNotificationsKeepsEndedTenantOverdueUntilSettled() {
        LocalDate today = LocalDate.of(2026, 5, 10);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .name("종료 임차인")
                .rentPrice(500_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 4, 1))
                .endDate(LocalDate.of(2026, 4, 20))
                .build();
        givenCandidates(tenant);
        givenActiveUser(user(false, true));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        DailyNotificationGenerator notificationService = dailyNotificationGenerator();

        int createdCount = createNotifications(notificationService, 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getType()).isEqualTo(NotificationType.OVERDUE);
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(LocalDate.of(2026, 4, 5));
        assertThat(notificationCaptor.getValue().getDaysAfterDueDate()).isEqualTo(35);
    }

    @Test
    void scheduledDueNotificationUsesBillingPolicyPaymentDayInsteadOfCurrentTenantField() {
        LocalDate today = LocalDate.of(2026, 7, 25);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        TenantBillingPolicy policy = billingPolicy("2026-07", BillingTiming.PREPAID);
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(tenant));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(policy));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(List.of());
        givenActiveUser(dueUser());
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.<FcmToken>of());

        int createdCount = createNotifications(dailyNotificationGenerator(), 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(LocalDate.of(2026, 7, 25));
    }

    @Test
    void scheduledDueNotificationIncludesFinalPostpaidBillingAfterContractEnd() {
        LocalDate today = LocalDate.of(2026, 8, 25);
        Tenant tenant = postpaidTenant();
        TenantBillingPolicy julyPolicy = billingPolicy("2026-07", BillingTiming.POSTPAID);
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(tenant));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(julyPolicy));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(List.of());
        givenActiveUser(dueUser());
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));

        int createdCount = createNotifications(dailyNotificationGenerator(), 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTargetDate()).isEqualTo(today);
    }

    @Test
    void scheduledDueNotificationSkipsPaidFinalPostpaidBilling() {
        LocalDate today = LocalDate.of(2026, 8, 25);
        Tenant tenant = postpaidTenant();
        Payment payment = PaymentFixture.builder()
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 7, 1))
                .paidAt(today)
                .amount(550_000L)
                .build();
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(tenant));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(billingPolicy("2026-07", BillingTiming.POSTPAID)));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(List.of(payment));
        givenActiveUser(dueUser());

        int createdCount = createNotifications(dailyNotificationGenerator(), 1L, today);

        assertThat(createdCount).isZero();
        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void scheduledDueNotificationCreatesOnlyOneWhenCurrentPrepaidAndPreviousPostpaidAreBothDue() {
        LocalDate today = LocalDate.of(2026, 8, 25);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .paymentDay(25)
                .billingTiming(BillingTiming.PREPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(tenant));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(
                        billingPolicy("2026-07", BillingTiming.POSTPAID),
                        billingPolicy("2026-08", BillingTiming.PREPAID)));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(List.of());
        givenActiveUser(dueUser());
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.<FcmToken>of());

        int createdCount = createNotifications(dailyNotificationGenerator(), 1L, today);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(any(Notification.class));
    }

    @Test
    void prepareForUserKeepsOnlyNewDecisionsWithoutSavingNotifications() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .roomId(1L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 5, 1))
                .endDate(today.plusMonths(3))
                .build();
        givenCandidates(tenant);
        givenActiveUser(UserFixture.builder()
                .userId(1L)
                .notifyDue(true)
                .notifyOverdue(false)
                .notifyContractExpiry(true)
                .build());
        given(dailyNotificationHistoryRepository.findAllByTenantIdInAndTypeInAndTargetDateIn(
                        eq(List.of(10L)),
                        eq(List.of(
                                NotificationType.DUE,
                                NotificationType.CONTRACT_EXPIRING,
                                NotificationType.CONTRACT_STARTING)),
                        any()))
                .willReturn(List.of(NotificationFixture.builder()
                        .tenantId(10L)
                        .userId(1L)
                        .type(NotificationType.DUE)
                        .targetDate(today)
                        .daysAfterDueDate(0)
                        .build()));

        PreparedDailyNotificationUser prepared = dailyNotificationGenerator().prepareForUser(1L, today);

        assertThat(prepared.preparationFailed()).isFalse();
        assertThat(prepared.decisionsByTenant()).containsOnlyKeys(10L);
        assertThat(prepared.decisionsByTenant().get(10L))
                .extracting(BillingNotificationDecision::type)
                .containsExactly(NotificationType.CONTRACT_EXPIRING);
        verify(notificationRepository, never()).save(any());
        verify(notificationRepository, never()).saveAll(any());
        verify(notificationRepository, never()).flush();
        verifyNoInteractions(fcmTokenRepository, notificationOutboxRepository);
    }

    @Test
    void createPreparedSavesDecisionsWithoutReadingUserOrDuplicateHistoryAgain() {
        LocalDate today = LocalDate.of(2026, 5, 6);
        BillingNotificationDecision decision = new BillingNotificationDecision(
                NotificationType.OVERDUE, today.minusDays(1), 1, "미납 알림", "101호 홍길동님의 임대료가 미납이에요.");
        PreparedDailyNotificationUser prepared =
                new PreparedDailyNotificationUser(1L, today, Map.of(10L, List.of(decision)), false);
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));

        int createdCount = dailyNotificationGenerator().createPrepared(prepared);

        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTenantId()).isEqualTo(10L);
        assertThat(notificationCaptor.getValue().getType()).isEqualTo(NotificationType.OVERDUE);
        verify(dailyNotificationHistoryRepository, never())
                .findAllByTenantIdInAndTypeInAndTargetDateIn(any(), any(), any());
        verify(dailyNotificationHistoryRepository, never()).findOverdueTenantIdsGeneratedOn(any(), any());
        verifyNoInteractions(
                userRepository,
                tenantRepository,
                tenantBillingPolicyRepository,
                paymentRepository,
                activeRoomNameReader);
    }

    @Test
    void missingRoomMarksPreparationFailedAndStillSavesOtherTenantsNotification() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant validTenant = tenant(10L, 1L, 5);
        Tenant missingRoomTenant = TenantFixture.builder()
                .tenantId(11L)
                .userId(1L)
                .roomId(2L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 5, 1))
                .build();
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(validTenant, missingRoomTenant));
        givenActiveUser(user(true, false));
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> invocation.getArgument(0));
        DailyNotificationGenerator generator = dailyNotificationGenerator();

        PreparedDailyNotificationUser prepared = generator.prepareForUser(1L, today);
        int createdCount = generator.createPrepared(prepared);

        assertThat(prepared.preparationFailed()).isTrue();
        assertThat(prepared.failedTenantIds()).containsExactly(11L);
        assertThat(prepared.decisionsByTenant()).containsOnlyKeys(10L);
        assertThat(createdCount).isEqualTo(1);
        verify(notificationRepository).save(notificationCaptor.capture());
        assertThat(notificationCaptor.getValue().getTenantId()).isEqualTo(10L);
    }

    @Test
    void unexpectedCalculationFailurePropagatesTheOriginalExceptionWithoutContinuing() {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant failingTenant = tenant(10L, 1L, 5);
        Tenant nextTenant = tenant(11L, 1L, 5);
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(failingTenant, nextTenant));
        givenActiveUser(user(true, false));
        BillingNotificationPolicy policy = mock(BillingNotificationPolicy.class);
        NullPointerException failure = new NullPointerException("예상하지 못한 계산 오류");
        given(policy.decide(any(), eq(today))).willThrow(failure);
        DailyNotificationGenerator generator = dailyNotificationGenerator(policy);

        assertThatThrownBy(() -> generator.prepareForUser(1L, today)).isSameAs(failure);

        verify(policy).decide(any(), eq(today));
        verify(notificationRepository, never()).save(any());
        verify(notificationRepository, never()).flush();
        verifyNoInteractions(fcmTokenRepository, notificationOutboxRepository);
    }

    @Test
    void contractStartsJoinExpiryPushAndKeepPreparedDecisionsAfterToggleOff() throws Exception {
        LocalDate today = LocalDate.of(2026, 5, 5);
        Tenant first = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .startDate(today.plusDays(3))
                .build();
        Tenant second = TenantFixture.builder()
                .tenantId(11L)
                .userId(1L)
                .startDate(today.plusDays(3))
                .build();
        Tenant ending = TenantFixture.builder()
                .tenantId(12L)
                .userId(1L)
                .startDate(today.minusMonths(1))
                .endDate(today.plusMonths(3))
                .build();
        User user = UserFixture.builder()
                .userId(1L)
                .notifyDue(false)
                .notifyOverdue(false)
                .notifyContractExpiry(true)
                .notifyContractStart(true)
                .build();
        givenActiveUser(user);
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(first, second, ending));
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L))
                .willReturn(List.of(fcmToken(201L, "token-1"), fcmToken(202L, "token-2")));
        AtomicLong id = new AtomicLong(100L);
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", id.getAndIncrement());
            return notification;
        });
        DailyNotificationGenerator generator = dailyNotificationGenerator();
        PreparedDailyNotificationUser prepared = generator.prepareForUser(1L, today);
        user.updateNotification(null, null, null, false, null);

        assertThat(generator.createPrepared(prepared)).isEqualTo(3);
        verify(notificationOutboxRepository).saveAll(outboxesCaptor.capture());
        List<NotificationOutboxEvent> outboxes = outboxesCaptor.getValue();
        assertThat(outboxes)
                .hasSize(2)
                .extracting(NotificationOutboxEvent::getNotificationId)
                .containsOnly(101L);
        PushContent payload =
                JsonMapper.builder().build().readValue(outboxes.getFirst().getPayloadJson(), PushContent.class);
        assertThat(payload.body()).isEqualTo("계약 시작 2건 · 계약 만료 1건을 확인해 주세요.");
        assertThat(payload.data())
                .containsEntry("type", "CONTRACT_STARTING")
                .containsEntry("targetDate", today.plusDays(3).toString())
                .containsEntry("notificationCount", "3")
                .doesNotContainKey("daysAfterDueDate");
        verifyNoInteractions(tenantBillingPolicyRepository, paymentRepository);
    }

    private DailyNotificationGenerator dailyNotificationGenerator() {
        return dailyNotificationGenerator(
                new BillingNotificationPolicy(new DefaultPaymentRuleEngine(new PaymentAllocationPolicy())));
    }

    private DailyNotificationGenerator dailyNotificationGenerator(BillingNotificationPolicy policy) {
        return new DailyNotificationGenerator(
                new DailyNotificationReader(
                        tenantRepository,
                        new TenantBillingDataLoader(tenantBillingPolicyRepository, paymentRepository),
                        policy,
                        userRepository,
                        dailyNotificationHistoryRepository,
                        activeRoomNameReader),
                new DailyNotificationAppender(
                        notificationRepository,
                        new NotificationOutboxWriter(
                                fcmTokenRepository,
                                notificationOutboxRepository,
                                JsonMapper.builder().build()),
                        fcmTokenRepository,
                        CLOCK));
    }

    private void givenCandidates(Tenant tenant) {
        given(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .willReturn(List.of(tenant));
        lenient()
                .when(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(
                        List.of(tenant.getTenantId())))
                .thenReturn(List.of(billingPolicy(tenant, YearMonth.from(tenant.getStartDate()))));
        lenient()
                .when(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(
                        tenant.getUserId(), List.of(tenant.getTenantId())))
                .thenReturn(List.of());
    }

    private TenantBillingPolicy billingPolicy(Tenant tenant, YearMonth effectiveFromMonth) {
        return TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(effectiveFromMonth.atDay(1))
                .rentPrice(tenant.getRentPrice())
                .maintenanceFee(tenant.getMaintenanceFee())
                .paymentDay(tenant.getPaymentDay())
                .build();
    }

    private TenantBillingPolicy billingPolicy(String effectiveFromMonth, BillingTiming billingTiming) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(YearMonth.parse(effectiveFromMonth).atDay(1))
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .paymentDay(25)
                .billingTiming(billingTiming)
                .build();
    }

    private Tenant postpaidTenant() {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .paymentDay(25)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
    }

    private User dueUser() {
        return UserFixture.builder()
                .userId(1L)
                .notifyDue(true)
                .notifyOverdue(false)
                .build();
    }

    private void givenActiveUser(User user) {
        given(userRepository.findByUserIdAndDeletedAtIsNull(user.getUserId())).willReturn(Optional.of(user));
    }

    private Tenant tenant(Long tenantId, Long userId, int paymentDay) {
        return TenantFixture.builder()
                .tenantId(tenantId)
                .userId(userId)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(500000L)
                .paymentDay(paymentDay)
                .startDate(LocalDate.of(2026, 5, 1))
                .build();
    }

    private User user(boolean notifyDue, boolean notifyOverdue) {
        return UserFixture.builder()
                .userId(1L)
                .notifyDue(notifyDue)
                .notifyOverdue(notifyOverdue)
                .build();
    }

    private FcmToken fcmToken(Long fcmTokenId, String value) {
        return FcmTokenFixture.builder()
                .fcmTokenId(fcmTokenId)
                .userId(1L)
                .value(value)
                .build();
    }
}
