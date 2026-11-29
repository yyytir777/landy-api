package com.landy.core.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.core.rental.alimtalk.AlimtalkTemplateFixture;
import com.landy.core.rental.alimtalk.application.send.AlimtalkDispatch;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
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
import com.landy.core.support.CoreJpaTest;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

/**
 * 요청 커밋 이후에 실제로 제출이 일어나는지 확인한다.
 *
 * <p>{@code @Transactional} 테스트는 커밋하지 않아 {@code AFTER_COMMIT} 리스너가 아예 돌지 않는다. 그래서 이
 * 검증만 트랜잭션 없이 돌리고 데이터를 직접 정리한다.
 */
@CoreJpaTest
@Import(TenantAlimtalkIntegrationConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class TenantAlimtalkAsyncDispatchIntegrationTest {

    @Autowired
    private TenantAlimtalkService tenantAlimtalkService;

    @Autowired
    private TransactionTemplate transactionTemplate;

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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private AlimtalkGateway alimtalkGateway;

    private Long userId;
    private Long tenantId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-09-18T03:00:00Z")).given(clock).instant();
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
        // Dispatch scenarios exercise a customer whose pre-V96 free grant remains available.
        jdbcTemplate.update(
                "INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining, contract_reserved, created_at, updated_at) VALUES (?, 30, 30, 0, 5, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                userId);
        Property property = propertyRepository.save(
                Property.builder().userId(userId).name("서초 빌라").build());
        Room room = roomRepository.save(Room.builder()
                .userId(userId)
                .propertyId(property.getPropertyId())
                .name("101")
                .build());
        tenantId = tenantRepository
                .save(Tenant.builder()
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
                        .build())
                .getTenantId();
    }

    @AfterEach
    void cleanUp() {
        alimtalkOutboxRepository.deleteAll();
        alimtalkRepository.deleteAll();
        paymentRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        propertyRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("요청이 커밋되면 제출이 시작되고 결과가 이력에 반영된다")
    void dispatchesAfterCommitAndRecordsResult() throws InterruptedException {
        AlimtalkPreviewResponse preview = tenantAlimtalkService.preview(userId, tenantId, ExternalAlimtalkType.OVERDUE);
        tenantAlimtalkService.sendOverdue(
                userId,
                tenantId,
                new SendOverdueAlimtalkCommand(YearMonth.parse(preview.billingMonth()), preview.confirmationToken()));

        ArgumentCaptor<AlimtalkDispatch> dispatch = ArgumentCaptor.forClass(AlimtalkDispatch.class);
        verify(alimtalkGateway, timeout(3_000)).submit(dispatch.capture(), any());
        String renderedProviderBody = AlimtalkTemplateFixture.OVERDUE_BODY;
        for (java.util.Map.Entry<String, String> variable :
                dispatch.getValue().variables().entrySet()) {
            renderedProviderBody = renderedProviderBody.replace(variable.getKey(), variable.getValue());
        }
        assertThat(renderedProviderBody).isEqualTo(preview.body());
        assertThat(dispatch.getValue().phone()).isEqualTo(preview.phone().replace("-", ""));
        assertThat(dispatch.getValue().variables().get("#{납부액}")).isEqualTo("4,000,000");
        assertThat(dispatch.getValue().variables().get("#{청구항목}")).contains("2026년 6월~9월");

        AlimtalkOutboxEvent dispatched = awaitTerminalStatus();
        assertThat(dispatched.getStatus()).isEqualTo(AlimtalkStatus.SENT);
        assertThat(dispatched.getMessageId()).isEqualTo("m1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment", "metadata"})
    @DisplayName("요청 후 공급자 제출 전에 잔액이나 승인 표시 정보가 바뀌면 제출하지 않는다")
    void changedOutstandingAfterEnqueueCancelsInsteadOfSubmitting(String change) throws InterruptedException {
        transactionTemplate.executeWithoutResult(status -> {
            AlimtalkPreviewResponse preview =
                    tenantAlimtalkService.preview(userId, tenantId, ExternalAlimtalkType.OVERDUE);
            tenantAlimtalkService.sendOverdue(
                    userId,
                    tenantId,
                    new SendOverdueAlimtalkCommand(
                            YearMonth.parse(preview.billingMonth()), preview.confirmationToken()));
            if (change.equals("payment"))
                paymentRepository.save(Payment.builder()
                        .userId(userId)
                        .tenantId(tenantId)
                        .billingMonth(LocalDate.of(2026, 8, 1))
                        .paidAt(LocalDate.of(2026, 9, 18))
                        .amount(200_000L)
                        .rentAmount(200_000L)
                        .maintenanceAmount(0L)
                        .paymentSource(PaymentSource.MANUAL)
                        .build());
            else
                jdbcTemplate.update(
                        "UPDATE alimtalk_templates SET provider_snapshot = ? WHERE type = ?",
                        AlimtalkTemplateFixture.approvedBasicSnapshot(
                                        "overdue-template", AlimtalkTemplateFixture.OVERDUE_BODY)
                                .replace("\"extra\":null", "\"extra\":\"새 부가 안내\""),
                        "OVERDUE");
        });

        AlimtalkOutboxEvent canceled = awaitTerminalStatus();
        assertThat(canceled.getStatus()).isEqualTo(AlimtalkStatus.FAILED);
        assertThat(canceled.getProviderCode()).isEqualTo("INELIGIBLE");
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    /** 비동기 제출이 결과를 기록할 때까지 기다린다. READY·PENDING은 아직 결과가 반영되지 않은 상태다. */
    private AlimtalkOutboxEvent awaitTerminalStatus() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        do {
            Optional<AlimtalkOutboxEvent> latest = alimtalkOutboxRepository.findAll().stream()
                    .max(Comparator.comparing(AlimtalkOutboxEvent::getAlimtalkOutboxEventId));
            if (latest.isPresent()
                    && !AlimtalkStatus.unfinished().contains(latest.get().getStatus())) {
                return latest.get();
            }
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("비동기 제출 결과가 기록되지 않았습니다.");
    }

    @Test
    @DisplayName("요청이 거절되면 이력도 제출도 없다")
    void rejectedRequestNeitherRecordsNorDispatches() {
        try {
            tenantAlimtalkService.sendOverdue(userId, tenantId, new SendOverdueAlimtalkCommand(YearMonth.of(2026, 7)));
        } catch (BusinessException ignored) {
            // 회차 불일치로 거절되는 것이 이 검증의 전제다.
        }

        assertThat(alimtalkRepository.findAll()).isEmpty();
        verify(alimtalkGateway, never()).submit(any(), any());
    }

    @Test
    @DisplayName("공급자가 거절하면 운영 알림으로 올린다")
    void reportsProviderRejectionAsAnOperationalError(CapturedOutput output) throws InterruptedException {
        given(alimtalkGateway.submit(any(), any()))
                .willReturn(new AlimtalkSubmission(AlimtalkStatus.FAILED, null, "2003"));

        tenantAlimtalkService.sendOverdue(userId, tenantId, new SendOverdueAlimtalkCommand(YearMonth.of(2026, 6)));

        assertThat(awaitTerminalStatus().getStatus()).isEqualTo(AlimtalkStatus.FAILED);
        // 자동 재전송이 없는 유료 메시지라 error로 올려 prod Sentry 이벤트가 되어야 한다.
        assertThat(output).contains("미납 알림톡 제출 미완료", "status=FAILED", "providerCode=2003");
    }

    @Test
    @DisplayName("접수 결과가 불명확하면 이력은 UNKNOWN으로 남고 운영 알림으로 올린다")
    void reportsUnknownSubmissionAsAnOperationalError(CapturedOutput output) throws InterruptedException {
        given(alimtalkGateway.submit(any(), any())).willReturn(AlimtalkSubmission.unknown());

        tenantAlimtalkService.sendOverdue(userId, tenantId, new SendOverdueAlimtalkCommand(YearMonth.of(2026, 6)));

        assertThat(awaitTerminalStatus().getStatus()).isEqualTo(AlimtalkStatus.UNKNOWN);
        assertThat(output).contains("미납 알림톡 제출 미완료", "status=UNKNOWN");
    }
}
