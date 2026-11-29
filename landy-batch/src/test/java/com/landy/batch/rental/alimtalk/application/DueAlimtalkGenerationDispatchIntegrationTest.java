package com.landy.batch.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkCandidate;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;
import com.landy.batch.rental.alimtalk.implementation.AlimtalkOutboxAudit;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkOutboxRecorder;
import com.landy.core.rental.alimtalk.AlimtalkTemplateFixture;
import com.landy.core.rental.alimtalk.application.send.AlimtalkDispatch;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger;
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

/**
 * outbox 생성과 발송이 분리돼도 저장 성공 건만 발송하고, 공급자 호출 전에 이력과 PENDING을 커밋하는지 검증한다.
 *
 * <p>테스트 트랜잭션 없이 실제 커밋을 수행한다. 공급자 대역은 별도 커넥션으로 상태를 조회하므로 외부 호출보다
 * 커밋이 늦거나 호출 전체가 하나의 DB 트랜잭션에 들어가면 실패한다.
 */
@SpringBootTest(
        classes = DueAlimtalkIntegrationConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:DueAlimtalkGenerationDispatchIntegrationTest;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false"
        })
class DueAlimtalkGenerationDispatchIntegrationTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 5);

    @Autowired
    private DueAlimtalkGenerator dueAlimtalkGenerator;

    @Autowired
    private DueAlimtalkOutboxDispatcher dueAlimtalkOutboxDispatcher;

    @Autowired
    private DueAlimtalkOutboxRecorder dueAlimtalkOutboxRecorder;

    @Autowired
    private AlimtalkOutboxAudit alimtalkOutboxAudit;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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

    private Long userId;
    private Long tenantId;

    @BeforeEach
    void setUp() {
        // 배치가 실제로 도는 시각(08:20 KST)에 맞춘다. 마감(08:55)을 넘긴 시각이면 발송 자체가 멈춘다.
        willReturn(Instant.parse("2026-09-04T23:20:00Z")).given(clock).instant();
        willReturn(ZoneId.of("Asia/Seoul")).given(clock).getZone();
        given(alimtalkGateway.isConfigured()).willReturn(true);
        AlimtalkTemplateFixture.seedSendable(alimtalkTemplateRepository);
        given(alimtalkGateway.submit(any(), any()))
                .willReturn(new AlimtalkSubmission(AlimtalkStatus.SENT, "m1", "2000"));

        User owner = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = owner.getUserId();
        seedLegacyAllowance(userId);

        Property property = propertyRepository.save(
                Property.builder().userId(userId).name("서초 빌라").build());
        Room room = roomRepository.save(Room.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .name("101")
                .build());
        Tenant tenant = Tenant.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .roomId(room.getRoomId())
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(1_000_000L)
                .maintenanceFee(0L)
                .depositAmount(0L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build();
        tenant.updateDueAlimtalkEnabled(true);
        tenantId = tenantRepository.save(tenant).getTenantId();
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.execute("alter table alimtalk_outbox drop constraint if exists ck_test_outbox_record_failure");
        jdbcTemplate.execute("alter table alimtalk_outbox drop constraint if exists ck_test_pending_failure");
        jdbcTemplate.update("delete from usage_reservations");
        jdbcTemplate.update("delete from usage_allowances");
        jdbcTemplate.update("delete from subscription_grants");
        alimtalkOutboxRepository.deleteAll();
        alimtalkRepository.deleteAll();
        paymentRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        propertyRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("늦은 공급자 응답이 운영자의 수동 종결을 덮어쓰지 않는다")
    void preservesManualResolutionWhenProviderReturnsLater() {
        willAnswer(invocation -> {
                    Long outboxId = Long.valueOf(invocation.getArgument(1, String.class));
                    // 운영자가 공급자 콘솔을 확인하고 어드민에서 닫은 결과다. 수동 종결은 landy-admin이 소유한다.
                    assertThat(jdbcTemplate.update("""
                                    update alimtalk_outbox
                                    set status = 'SENT', message_id = 'console-message', provider_code = 'MANUAL',
                                        updated_at = ?
                                    where alimtalk_outbox_event_id = ? and status = 'PENDING' and deleted_at is null
                                    """, LocalDateTime.now(clock), outboxId))
                            .isEqualTo(1);
                    return AlimtalkSubmission.unknown();
                })
                .given(alimtalkGateway)
                .submit(any(), any());
        createForUser(userId, TARGET_DATE);

        dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 100);

        assertThat(alimtalkOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.SENT);
            assertThat(outbox.getMessageId()).isEqualTo("console-message");
            assertThat(outbox.getProviderCode()).isEqualTo("MANUAL");
        });
    }

    @Test
    @DisplayName("탈퇴로 삭제된 제출 시도에는 늦은 공급자 응답을 저장하지 않는다")
    void preservesDeletedAttemptWhenProviderReturnsLater() {
        willAnswer(invocation -> {
                    Long outboxId = Long.valueOf(invocation.getArgument(1, String.class));
                    jdbcTemplate.update(
                            "update alimtalk_outbox set deleted_at = ? where alimtalk_outbox_event_id = ?",
                            LocalDateTime.now(clock),
                            outboxId);
                    return new AlimtalkSubmission(AlimtalkStatus.SENT, "late-message", "2000");
                })
                .given(alimtalkGateway)
                .submit(any(), any());
        createForUser(userId, TARGET_DATE);

        dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 100);

        assertThat(alimtalkOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
            assertThat(outbox.isDeleted()).isTrue();
            assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.PENDING);
            assertThat(outbox.getMessageId()).isNull();
        });
    }

    @Test
    @DisplayName("제출을 시작하는 시점에 이력 행이 이미 커밋돼 있다")
    void commitsHistoryBeforeSubmitting() throws Exception {
        AtomicReference<AlimtalkStatus> statusSeenBySubmit = new AtomicReference<>();
        AtomicReference<Boolean> transactionActiveAtSubmit = new AtomicReference<>();
        willAnswer(invocation -> {
                    // 같은 스레드에서 읽으면 커밋 전 행도 보인다. 다른 스레드는 자기 커넥션을 쓰므로 커밋된 것만
                    // 볼 수 있다. 저장이 제출보다 늦거나 같은 트랜잭션에 묶이면 여기서 빈 목록이 온다.
                    transactionActiveAtSubmit.set(TransactionSynchronizationManager.isActualTransactionActive());
                    statusSeenBySubmit.set(readCommittedStatusFromAnotherConnection());
                    return new AlimtalkSubmission(AlimtalkStatus.SENT, "m1", "2000");
                })
                .given(alimtalkGateway)
                .submit(any(), any());

        assertThat(createForUser(userId, TARGET_DATE).created()).isEqualTo(1);
        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(readCommittedStatusFromAnotherConnection()).isEqualTo(AlimtalkStatus.READY);

        assertThat(dueAlimtalkOutboxDispatcher
                        .dispatchReadyUntilDrained(TARGET_DATE, 100)
                        .accepted())
                .isEqualTo(1);

        assertThat(transactionActiveAtSubmit.get())
                .as("외부 호출이 트랜잭션 안에서 일어나면 왕복 내내 DB 커넥션이 묶인다")
                .isFalse();
        assertThat(statusSeenBySubmit.get())
                .as("제출 전에 이력이 커밋돼 있어야 재시작이 같은 세입자를 다시 보내지 않는다")
                .isEqualTo(AlimtalkStatus.PENDING);
        assertThat(alimtalkOutboxRepository.findAll())
                .singleElement()
                .satisfies(outbox -> assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.SENT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("10건 중 outbox INSERT 3건이 실패하면 성공한 7건만 다음 발송 단계에서 제출한다")
    void keepsSevenSuccessfulRequestsWhenThreeOutboxInsertsFail(boolean separateUsers) {
        List<Long> userIds = new ArrayList<>();
        userIds.add(userId);
        Long existingPropertyId =
                tenantRepository.findById(tenantId).orElseThrow().getPropertyId();
        for (int index = 1; index < 10; index++) {
            Long ownerId = userId;
            Long propertyId = existingPropertyId;
            if (separateUsers) {
                ownerId = userRepository
                        .save(User.builder()
                                .email(UUID.randomUUID() + "@example.com")
                                .provider(OAuthProvider.GOOGLE)
                                .userStatus(UserStatus.VERIFIED)
                                .build())
                        .getUserId();
                propertyId = propertyRepository
                        .save(Property.builder().userId(ownerId).name("빌라").build())
                        .getPropertyId();
                userIds.add(ownerId);
                seedLegacyAllowance(ownerId);
            }
            saveTenant(ownerId, propertyId, "호실" + index);
        }
        // 실제 DB 제약 위반은 recorder 트랜잭션을 롤백한다. 이력 INSERT까지 함께 되돌아가는지 검증한다.
        jdbcTemplate.execute("alter table alimtalks alter column alimtalk_id restart with 1");
        jdbcTemplate.execute(
                "alter table alimtalk_outbox add constraint ck_test_outbox_record_failure check (mod(alimtalk_id, 3) <> 0)");
        DueAlimtalkGenerationResult generation = DueAlimtalkGenerationResult.empty();
        for (Long ownerId : userIds) {
            generation = generation.plus(createForUser(ownerId, TARGET_DATE));
        }

        assertThat(generation.created()).isEqualTo(7);
        assertThat(generation.recordFailures()).isEqualTo(3);
        assertThat(generation.hasFailures()).isTrue();
        assertThat(alimtalkRepository.findAll()).hasSize(7);
        assertThat(alimtalkOutboxRepository.findAll())
                .hasSize(7)
                .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.READY));
        verify(alimtalkGateway, never()).submit(any(), any());

        var dispatch = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 3);

        assertThat(dispatch.processed()).isEqualTo(7);
        assertThat(dispatch.accepted()).isEqualTo(7);
        assertThat(dispatch.hasFailures()).isFalse();
        assertThat(alimtalkOutboxRepository.findAll())
                .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.SENT));
        verify(alimtalkGateway, times(7)).submit(any(), any());

        jdbcTemplate.execute("alter table alimtalk_outbox drop constraint ck_test_outbox_record_failure");
        DueAlimtalkGenerationResult restarted = DueAlimtalkGenerationResult.empty();
        for (Long ownerId : userIds) {
            restarted = restarted.plus(createForUser(ownerId, TARGET_DATE));
        }
        assertThat(restarted.created()).isEqualTo(3);
        assertThat(restarted.hasFailures()).isFalse();
        assertThat(alimtalkRepository.findAll()).hasSize(10);
        verify(alimtalkGateway, times(7)).submit(any(), any());

        assertThat(dueAlimtalkOutboxDispatcher
                        .dispatchReadyUntilDrained(TARGET_DATE, 3)
                        .accepted())
                .isEqualTo(3);
        verify(alimtalkGateway, times(10)).submit(any(), any());
    }

    @Test
    @DisplayName("한 임차인의 호실 누락은 준비 실패로 남기고 같은 임대인의 정상 임차인은 생성하고 발송한다")
    void isolatesMissingRoomDuringPreparation() {
        Tenant first = tenantRepository.findById(tenantId).orElseThrow();
        Tenant other = saveTenant(userId, first.getPropertyId(), "102");
        roomRepository.deleteById(first.getRoomId());

        PreparedDueAlimtalkUser prepared = dueAlimtalkGenerator.prepareForUser(userId, TARGET_DATE);
        var result = dueAlimtalkGenerator.createPrepared(prepared);

        assertThat(prepared.preparationFailures()).isEqualTo(1);
        assertThat(prepared.candidates())
                .extracting(DueAlimtalkCandidate::tenantId)
                .containsExactly(other.getTenantId());
        assertThat(result.created()).isEqualTo(1);
        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(dueAlimtalkOutboxDispatcher
                        .dispatchReadyUntilDrained(TARGET_DATE, 100)
                        .accepted())
                .isEqualTo(1);
        assertThat(alimtalkRepository.findAll())
                .singleElement()
                .extracting(Alimtalk::getRecipientId)
                .isEqualTo(other.getTenantId());
    }

    @Test
    @DisplayName("생성 직후 중단돼 READY가 남아도 재생성 없이 발송을 이어간다")
    void dispatchesExistingReadyOutboxAfterRestart() {
        assertThat(createForUser(userId, TARGET_DATE).created()).isEqualTo(1);
        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        verify(alimtalkGateway, never()).submit(any(), any());

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.accepted()).isEqualTo(1);
        assertThat(alimtalkRepository.findAll()).hasSize(1);
        assertThat(dueAlimtalkOutboxDispatcher
                        .dispatchReadyUntilDrained(TARGET_DATE, 1)
                        .processed())
                .isZero();
        verify(alimtalkGateway).submit(any(), any());
    }

    @Test
    @DisplayName("PENDING은 재시작에서도 자동 재발송하지 않는다")
    void doesNotResubmitPendingOutbox() {
        createForUser(userId, TARGET_DATE);
        markPending(alimtalkOutboxRepository.findAll().getFirst().getAlimtalkOutboxEventId());

        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);
        assertThat(result.processed()).isZero();
        // 남은 PENDING은 이 Step이 판정하지 않는다. 재전송이 곧 이중 과금이라 손대지 않고,
        // 발송 창이 닫힌 뒤 dailyDispatchAuditJob이 잔여로 세어 운영 알림을 올린다.
        assertThat(result.hasFailures()).isFalse();

        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(alimtalkOutboxRepository.findAll())
                .singleElement()
                .extracting(AlimtalkOutboxEvent::getStatus)
                .isEqualTo(AlimtalkStatus.PENDING);
    }

    @Test
    @DisplayName("PENDING 커밋이 실패하면 공급자를 호출하지 않는다")
    void doesNotSubmitBeforePendingCommitSucceeds() {
        createForUser(userId, TARGET_DATE);
        jdbcTemplate.execute(
                "alter table alimtalk_outbox add constraint ck_test_pending_failure check (status <> 'PENDING')");

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.processed()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(alimtalkOutboxRepository.findAll())
                .singleElement()
                .extracting(AlimtalkOutboxEvent::getStatus)
                .isEqualTo(AlimtalkStatus.READY);
    }

    @Test
    @DisplayName("공급자 거절과 결과 불명은 발송 실패로 기록하고 다음 실행에서 다시 제출하지 않는다")
    void recordsRejectedAndUnknownSubmissionsWithoutRetrying() {
        Tenant first = tenantRepository.findById(tenantId).orElseThrow();
        saveTenant(userId, first.getPropertyId(), "102");
        assertThat(createForUser(userId, TARGET_DATE).created()).isEqualTo(2);
        given(alimtalkGateway.submit(any(), any()))
                .willReturn(new AlimtalkSubmission(AlimtalkStatus.FAILED, null, "3000"), AlimtalkSubmission.unknown());

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.processed()).isEqualTo(2);
        assertThat(result.accepted()).isZero();
        assertThat(result.failed()).isEqualTo(2);
        assertThat(result.hasFailures()).isTrue();
        assertThat(alimtalkOutboxRepository.findAll())
                .extracting(AlimtalkOutboxEvent::getStatus)
                .containsExactlyInAnyOrder(AlimtalkStatus.FAILED, AlimtalkStatus.UNKNOWN);
        assertThat(dueAlimtalkOutboxDispatcher
                        .dispatchReadyUntilDrained(TARGET_DATE, 1)
                        .processed())
                .isZero();
        verify(alimtalkGateway, times(2)).submit(any(), any());
        // 거절은 예약을 반환하고, 결과 불명은 운영자 확인 전까지 예약을 유지하며 일일 점검에 남는다.
        assertThat(alimtalkAllowance()).containsExactly(29, 1);
        assertThat(alimtalkOutboxAudit.countUnresolvedBefore(
                        LocalDateTime.now(clock).plusSeconds(1)))
                .isOne();
    }

    @Test
    @DisplayName("무제한(Pro) 근거로 접수한 결과 불명은 무료 횟수를 묶지 않으므로 일일 점검에 세지 않는다")
    void unlimitedUnknownSubmissionIsNotCountedAsUnresolved() {
        // 배치 테스트 스키마는 core 매핑으로 만들어지므로 사용자 경로가 읽는 컬럼만 넣는다.
        jdbcTemplate.update(
                """
                insert into subscription_grants (user_id, entitlement_key, starts_at, permanent, created_at, updated_at)
                values (?, 'PRO', ?, true, ?, ?)
                """,
                userId,
                Instant.parse("2026-01-01T00:00:00Z").atOffset(ZoneOffset.UTC),
                LocalDateTime.now(clock),
                LocalDateTime.now(clock));
        assertThat(createForUser(userId, TARGET_DATE).created()).isEqualTo(1);
        given(alimtalkGateway.submit(any(), any())).willReturn(AlimtalkSubmission.unknown());

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.failed()).isEqualTo(1);
        assertThat(alimtalkOutboxRepository.findAll())
                .extracting(AlimtalkOutboxEvent::getStatus)
                .containsExactly(AlimtalkStatus.UNKNOWN);
        assertThat(jdbcTemplate.queryForObject(
                        "select unlimited from usage_reservations where user_id = ?", Boolean.class, userId))
                .isTrue();
        // Pro 예약은 잔액을 바꾸지 않았으므로 운영자가 닫지 않아도 매일 실패로 보고할 이유가 없다.
        assertThat(alimtalkAllowance()).containsExactly(30, 0);
        assertThat(alimtalkOutboxAudit.countUnresolvedBefore(
                        LocalDateTime.now(clock).plusSeconds(1)))
                .isZero();
    }

    @Test
    @DisplayName("생성 이후 알림톡을 끈 임차인은 건너뛰고 다음 페이지의 정상 임차인을 발송한다")
    void skipsOptedOutTenantAndContinuesWithTheNextPage() {
        Tenant first = tenantRepository.findById(tenantId).orElseThrow();
        Tenant other = saveTenant(userId, first.getPropertyId(), "102");
        dueAlimtalkGenerator.createPrepared(new PreparedDueAlimtalkUser(
                userId,
                TARGET_DATE,
                List.of(
                        new DueAlimtalkCandidate(first.getTenantId(), YearMonth.from(TARGET_DATE), 1_000_000L),
                        new DueAlimtalkCandidate(other.getTenantId(), YearMonth.from(TARGET_DATE), 1_000_000L)),
                0,
                0));
        first.updateDueAlimtalkEnabled(false);
        tenantRepository.saveAndFlush(first);

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.processed()).isEqualTo(2);
        assertThat(result.skipped()).isEqualTo(1);
        assertThat(result.accepted()).isEqualTo(1);
        assertThat(alimtalkOutboxRepository.findAll())
                .extracting(AlimtalkOutboxEvent::getStatus)
                .containsExactlyInAnyOrder(AlimtalkStatus.FAILED, AlimtalkStatus.SENT);
        assertThat(alimtalkOutboxRepository.findAll())
                .filteredOn(outbox -> outbox.getStatus() == AlimtalkStatus.FAILED)
                .singleElement()
                .extracting(AlimtalkOutboxEvent::getProviderCode)
                .isEqualTo("INELIGIBLE");
        verify(alimtalkGateway).submit(any(), any());
        // 제출하지 않은 건의 예약은 반환하고 접수된 건만 소비한다.
        assertThat(alimtalkAllowance()).containsExactly(29, 0);
        assertThat(reservationStatuses()).containsExactlyInAnyOrder("RELEASED", "CONSUMED");
    }

    @Test
    @DisplayName("생성 이후 완납한 임차인에게 저장 당시 금액으로 발송하지 않는다")
    void rechecksPaymentBeforeDispatch() {
        createForUser(userId, TARGET_DATE);
        savePayment(1_000_000L);

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.skipped()).isEqualTo(1);
        assertThat(result.accepted()).isZero();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("생성 이후 부분 납부하면 현재 미납액을 안내하고 발송 이력에도 같은 금액을 남긴다")
    void recordsTheRevalidatedAmountBeforeDispatch() {
        createForUser(userId, TARGET_DATE);
        savePayment(400_000L);
        AtomicReference<Long> committedAmountAtSubmit = new AtomicReference<>();
        AtomicReference<AlimtalkDispatch> submittedMessage = new AtomicReference<>();
        willAnswer(invocation -> {
                    submittedMessage.set(invocation.getArgument(0));
                    committedAmountAtSubmit.set(CompletableFuture.supplyAsync(() ->
                                    alimtalkRepository.findAll().getFirst().getAmount())
                            .get(5, TimeUnit.SECONDS));
                    return new AlimtalkSubmission(AlimtalkStatus.SENT, "m1", "2000");
                })
                .given(alimtalkGateway)
                .submit(any(), any());

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.accepted()).isEqualTo(1);
        assertThat(committedAmountAtSubmit.get()).isEqualTo(600_000L);
        assertThat(submittedMessage.get().variables()).containsEntry("#{납부액}", "600,000");
        assertThat(alimtalkRepository.findAll())
                .singleElement()
                .extracting(Alimtalk::getAmount)
                .isEqualTo(600_000L);
    }

    @Test
    @DisplayName("생성 이후 마감 시각이 지나면 READY를 외부에 제출하지 않는다")
    void rechecksDeadlineBeforeDispatch() {
        createForUser(userId, TARGET_DATE);
        willReturn(Instant.parse("2026-09-05T00:10:00Z")).given(clock).instant();

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.accepted()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(alimtalkOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.FAILED);
            assertThat(outbox.getProviderCode()).isEqualTo("EXPIRED");
        });
        // 기한이 지나 제출하지 않은 요청은 생성 단계가 예약한 무료 횟수를 돌려받는다.
        assertThat(alimtalkAllowance()).containsExactly(30, 0);
        assertThat(reservationStatuses()).containsExactly("RELEASED");
    }

    @Test
    @DisplayName("지난 날짜의 납부일 READY만 만료 처리하고 수동 미납 알림톡과 미래 날짜는 건드리지 않는다")
    void expiresStaleDueOutboxWithoutProcessingOtherTypesOrFutureDates() {
        LocalDate yesterday = TARGET_DATE.minusDays(1);
        Alimtalk stale = alimtalkRepository.saveAndFlush(Alimtalk.toTenant(
                userId,
                tenantId,
                AlimtalkType.DUE,
                AlimtalkTrigger.SCHEDULED,
                YearMonth.from(yesterday),
                yesterday,
                1_000_000L));
        Alimtalk manual = alimtalkRepository.saveAndFlush(Alimtalk.toTenant(
                userId,
                tenantId,
                AlimtalkType.OVERDUE,
                AlimtalkTrigger.MANUAL,
                YearMonth.from(TARGET_DATE),
                TARGET_DATE,
                1_000_000L));
        Alimtalk future = alimtalkRepository.saveAndFlush(Alimtalk.toTenant(
                userId,
                tenantId,
                AlimtalkType.DUE,
                AlimtalkTrigger.SCHEDULED,
                YearMonth.from(TARGET_DATE),
                TARGET_DATE.plusDays(1),
                1_000_000L));
        Long staleOutboxId = alimtalkOutboxRepository
                .saveAndFlush(AlimtalkOutboxEvent.ready(stale.getAlimtalkId()))
                .getAlimtalkOutboxEventId();
        alimtalkOutboxRepository.saveAndFlush(AlimtalkOutboxEvent.ready(manual.getAlimtalkId()));
        alimtalkOutboxRepository.saveAndFlush(AlimtalkOutboxEvent.ready(future.getAlimtalkId()));

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.processed()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(alimtalkOutboxRepository
                        .findById(staleOutboxId)
                        .orElseThrow()
                        .getProviderCode())
                .isEqualTo("EXPIRED");
        assertThat(alimtalkOutboxRepository.findAll())
                .filteredOn(outbox -> !outbox.getAlimtalkOutboxEventId().equals(staleOutboxId))
                .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.READY));
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("미발송 종료는 READY만 닫고 선점된 PENDING과 삭제된 시도는 건드리지 않는다")
    void discardClosesOnlyActiveReadyAttempts() {
        Tenant first = tenantRepository.findById(tenantId).orElseThrow();
        saveTenant(userId, first.getPropertyId(), "102");
        saveTenant(userId, first.getPropertyId(), "103");
        assertThat(createForUser(userId, TARGET_DATE).created()).isEqualTo(3);
        List<Long> outboxIds = alimtalkOutboxRepository.findAll().stream()
                .map(AlimtalkOutboxEvent::getAlimtalkOutboxEventId)
                .sorted()
                .toList();
        Long readyId = outboxIds.get(0);
        Long pendingId = outboxIds.get(1);
        Long deletedId = outboxIds.get(2);
        markPending(pendingId);
        jdbcTemplate.update(
                "update alimtalk_outbox set deleted_at = ? where alimtalk_outbox_event_id = ?",
                LocalDateTime.now(clock),
                deletedId);

        // 어드민 수동 종료도 같은 조건을 자기 저장소에 둔다. 이 경계가 갈라지면 제출 중인 건이 거짓 실패로 닫힌다.
        assertThat(dueAlimtalkOutboxRecorder.discardReady(readyId, "EXPIRED")).isTrue();
        assertThat(dueAlimtalkOutboxRecorder.discardReady(pendingId, "EXPIRED")).isFalse();
        assertThat(dueAlimtalkOutboxRecorder.discardReady(deletedId, "EXPIRED")).isFalse();

        assertThat(alimtalkOutboxRepository.findById(readyId)).get().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.FAILED);
            assertThat(outbox.getProviderCode()).isEqualTo("EXPIRED");
        });
        assertThat(alimtalkOutboxRepository.findById(pendingId)).get().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.PENDING);
            assertThat(outbox.getProviderCode()).isNull();
        });
        assertThat(alimtalkOutboxRepository.findById(deletedId)).get().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.READY);
            assertThat(outbox.getProviderCode()).isNull();
        });
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("공급자 설정이 사라지면 READY를 남기고 이번 실행의 발송 실패로 보고한다")
    void reportsUnconfiguredGatewayWithoutDiscardingReadyOutbox() {
        createForUser(userId, TARGET_DATE);
        given(alimtalkGateway.isConfigured()).willReturn(false);

        var result = dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 1);

        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.hasFailures()).isTrue();
        assertThat(alimtalkOutboxRepository.findAll())
                .singleElement()
                .extracting(AlimtalkOutboxEvent::getStatus)
                .isEqualTo(AlimtalkStatus.READY);
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    private void savePayment(long amount) {
        paymentRepository.saveAndFlush(Payment.builder()
                .userId(userId)
                .tenantId(tenantId)
                .billingMonth(TARGET_DATE.withDayOfMonth(1))
                .paidAt(TARGET_DATE)
                .amount(amount)
                .rentAmount(amount)
                .maintenanceAmount(0L)
                .paymentSource(PaymentSource.MANUAL)
                .build());
    }

    /** 사용 가능·예약 중인 무료 알림톡 횟수다. */
    private void seedLegacyAllowance(Long ownerId) {
        jdbcTemplate.update(
                "INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining, contract_reserved, created_at, updated_at) VALUES (?, 30, 30, 0, 5, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                ownerId);
    }

    private List<Integer> alimtalkAllowance() {
        return jdbcTemplate.queryForObject(
                "select alimtalk_remaining, alimtalk_reserved from usage_allowances where user_id = ?",
                (row, index) -> List.of(row.getInt(1), row.getInt(2)),
                userId);
    }

    private List<String> reservationStatuses() {
        return jdbcTemplate.queryForList(
                "select status from usage_reservations where user_id = ? and feature = 'ALIMTALK'",
                String.class,
                userId);
    }

    /** 제출 직후 프로세스가 죽어 결과 없이 PENDING만 남은 상태를 만든다. */
    private void markPending(Long outboxId) {
        jdbcTemplate.update(
                "update alimtalk_outbox set status = 'PENDING', submitted_at = ? where alimtalk_outbox_event_id = ?",
                LocalDateTime.now(clock),
                outboxId);
    }

    private Tenant saveTenant(Long ownerId, Long propertyId, String roomName) {
        Room room = roomRepository.save(Room.builder()
                .userId(ownerId)
                .propertyId(propertyId)
                .name(roomName)
                .build());
        Tenant tenant = Tenant.builder()
                .userId(ownerId)
                .propertyId(propertyId)
                .roomId(room.getRoomId())
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(1_000_000L)
                .maintenanceFee(0L)
                .depositAmount(0L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build();
        tenant.updateDueAlimtalkEnabled(true);
        return tenantRepository.save(tenant);
    }

    /** 별도 스레드는 자기 커넥션·자기 트랜잭션을 쓰므로 커밋된 행만 본다. */
    private AlimtalkStatus readCommittedStatusFromAnotherConnection() throws Exception {
        return CompletableFuture.supplyAsync(() -> {
                    List<AlimtalkOutboxEvent> committed = alimtalkOutboxRepository.findAll();
                    return committed.isEmpty() ? null : committed.getFirst().getStatus();
                })
                .get(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("같은 회차·같은 날짜의 이력이 이미 커밋돼 있으면 제출하지 않는다")
    void doesNotSubmitWhenAlreadyRecorded() {
        alimtalkRepository.saveAndFlush(Alimtalk.toTenant(
                userId,
                tenantId,
                AlimtalkType.DUE,
                AlimtalkTrigger.SCHEDULED,
                YearMonth.of(2026, 9),
                TARGET_DATE,
                1_000_000L));

        assertThat(createForUser(userId, TARGET_DATE).created()).isZero();
        assertThat(dueAlimtalkOutboxDispatcher
                        .dispatchReadyUntilDrained(TARGET_DATE, 100)
                        .processed())
                .isZero();

        verify(alimtalkGateway, never()).submit(any(), any());
        assertThat(alimtalkRepository.findAll()).hasSize(1);
    }

    /** 준비와 저장을 이어 부르는 테스트 편의 메서드다. 프로덕션에서는 Step이 두 단계를 나눠 호출한다. */
    private DueAlimtalkGenerationResult createForUser(Long userId, LocalDate targetDate) {
        return dueAlimtalkGenerator.createPrepared(dueAlimtalkGenerator.prepareForUser(userId, targetDate));
    }
}
