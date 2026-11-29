package com.landy.batch.notification.infra.batch.dailynotification;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_GENERATION_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_JOB_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.TARGET_DATE_PARAMETER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.util.Pair;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.batch.global.config.BatchExecutorConfig;
import com.landy.batch.global.config.BatchInfrastructureConfig;
import com.landy.batch.global.infra.batch.launch.BatchLaunchLock;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.application.send.NotificationDispatchService;
import com.landy.batch.notification.implementation.DailyNotificationAppender;
import com.landy.batch.notification.implementation.DailyNotificationReader;
import com.landy.batch.notification.implementation.policy.BillingNotificationPolicy;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

/** 실제 DB 제약 실패로 사용자별 롤백·발송·같은 날짜 재시작을 함께 검증한다. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        classes = DailyNotificationChunkIntegrationTest.TestApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:notification-chunk;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE",
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:org/springframework/batch/core/schema-h2.sql",
            "notification.schedule.user-page-size=10",
            "notification.schedule.chunk-size=10"
        })
class DailyNotificationChunkIntegrationTest {

    private static final LocalDate FAILURE_DATE = LocalDate.of(2026, 9, 5);
    private static final LocalDate SUCCESS_DATE = FAILURE_DATE.plusDays(1);
    private static final String FAILURE_CONSTRAINT = "test_notification_outbox_rejected_user";

    @Autowired
    private DateBasedBatchJobLauncher launcher;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    @Qualifier(BatchExecutorConfig.BATCH_TASK_EXECUTOR) private ThreadPoolTaskExecutor batchTaskExecutor;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationOutboxEventRepository outboxRepository;

    @MockitoSpyBean
    private DailyNotificationGenerator notificationGenerator;

    @MockitoBean
    private PushGateway pushGateway;

    private final List<String> attemptedTokens = new CopyOnWriteArrayList<>();

    @BeforeEach
    void resetDomainDataAndGateway() {
        jdbcTemplate.execute("ALTER TABLE notification_outbox DROP CONSTRAINT IF EXISTS " + FAILURE_CONSTRAINT);
        outboxRepository.deleteAll();
        notificationRepository.deleteAll();
        fcmTokenRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        userRepository.deleteAll();
        attemptedTokens.clear();
        given(pushGateway.sendEach(anyList())).willAnswer(invocation -> {
            List<Pair<String, PushContent>> messages = invocation.getArgument(0);
            attemptedTokens.addAll(messages.stream().map(Pair::getFirst).toList());
            return messages.stream()
                    .map(message -> PushSendResult.success("message-" + message.getFirst()))
                    .toList();
        });
    }

    @Test
    void writesEachUserInItsOwnTransactionAndDispatchesAllTen() throws Exception {
        List<Long> userIds = saveTenUsers(SUCCESS_DATE);
        Long startOnlyUser = userIds.getFirst();
        jdbcTemplate.update("""
                update users set notify_due = false, notify_overdue = false,
                    notify_contract_expiry = false, notify_contract_start = true
                where user_id = ?
                """, startOnlyUser);
        jdbcTemplate.update(
                "update tenants set start_date = ? where user_id = ?", SUCCESS_DATE.plusDays(3), startOnlyUser);

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, SUCCESS_DATE);
        JobExecution execution = awaitTerminalExecution(SUCCESS_DATE, null);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        StepExecution generation = step(execution, DAILY_NOTIFICATION_GENERATION_STEP_NAME);
        assertThat(generation.getReadCount()).isEqualTo(10);
        assertThat(generation.getWriteCount()).isEqualTo(10);
        assertThat(generation.getWriteSkipCount()).isZero();
        // Batch의 commitCount는 chunk 트랜잭션 수(no-op)이고, 실제 DB 커밋은 사용자마다 따로 일어난다.
        assertThat(generation.getCommitCount()).isEqualTo(1);
        verify(notificationGenerator, times(10)).createPrepared(any(PreparedDailyNotificationUser.class));
        assertSentUsers(userIds);
        assertThat(notificationRepository.findAll().stream()
                        .filter(notification -> notification.getUserId().equals(startOnlyUser))
                        .toList())
                .singleElement()
                .satisfies(notification -> {
                    assertThat(notification.getType())
                            .isEqualTo(com.landy.core.notification.domain.type.NotificationType.CONTRACT_STARTING);
                    assertThat(notification.getTargetDate()).isEqualTo(SUCCESS_DATE.plusDays(3));
                });
        assertThat(attemptedTokens).containsExactlyInAnyOrderElementsOf(tokensFor(userIds));
        assertThat(step(execution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME).getWriteCount())
                .isEqualTo(10);
    }

    @Test
    void commitsOtherUsersWhenThreeUsersViolateAConstraintAndReplaysOnlyThoseUsers(CapturedOutput output)
            throws Exception {
        List<Long> userIds = saveTenUsers(FAILURE_DATE);
        Set<Long> failedUserIds = Set.of(userIds.get(1), userIds.get(4), userIds.get(7));
        String failedIdsSql = failedUserIds.stream().map(String::valueOf).collect(Collectors.joining(", "));
        jdbcTemplate.execute("ALTER TABLE notification_outbox ADD CONSTRAINT " + FAILURE_CONSTRAINT
                + " CHECK (user_id NOT IN (" + failedIdsSql + "))");

        // 실제 프록시 트랜잭션에서 제약을 위반한 사용자만 되감기고 앞선 사용자의 저장은 남는지 확인한다.
        assertThat(notificationGenerator.createPrepared(
                        notificationGenerator.prepareForUser(userIds.getFirst(), FAILURE_DATE)))
                .isEqualTo(1);
        assertThatThrownBy(() -> notificationGenerator.createPrepared(
                        notificationGenerator.prepareForUser(userIds.get(1), FAILURE_DATE)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(notificationRepository.count()).isEqualTo(1);
        assertThat(outboxRepository.count()).isEqualTo(1);
        notificationRepository.deleteAll();
        outboxRepository.deleteAll();
        clearInvocations(notificationGenerator);

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, FAILURE_DATE);
        JobExecution failedExecution = awaitTerminalExecution(FAILURE_DATE, null);

        assertThat(failedExecution.getStatus()).isEqualTo(BatchStatus.FAILED);
        StepExecution generation = step(failedExecution, DAILY_NOTIFICATION_GENERATION_STEP_NAME);
        assertThat(generation.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(generation.getReadCount()).isEqualTo(10);
        assertThat(generation.getWriteCount()).isEqualTo(10);
        assertThat(generation.getWriteSkipCount()).isZero();
        assertThat(generation.getExitStatus().getExitCode()).isEqualTo("COMPLETED_WITH_USER_FAILURES");
        assertThat(generation.getExitStatus().getExitDescription()).contains("failedUsers=3", "writeFailedUsers=3");
        verify(notificationGenerator, times(10)).createPrepared(any(PreparedDailyNotificationUser.class));
        List<Long> succeededUserIds = userIds.stream()
                .filter(userId -> !failedUserIds.contains(userId))
                .toList();
        assertSentUsers(succeededUserIds);
        assertThat(attemptedTokens).containsExactlyInAnyOrderElementsOf(tokensFor(succeededUserIds));
        assertThat(step(failedExecution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME)
                        .getWriteCount())
                .isEqualTo(7);
        assertThat(output).contains("Batch 실행 비정상 종료", "사용자 예약 알림 저장 실패", "writeFailedUsers=3");

        jdbcTemplate.execute("ALTER TABLE notification_outbox DROP CONSTRAINT " + FAILURE_CONSTRAINT);
        clearInvocations(notificationGenerator);
        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, FAILURE_DATE);
        JobExecution restartedExecution = awaitTerminalExecution(FAILURE_DATE, failedExecution.getId());

        assertThat(restartedExecution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(restartedExecution.getJobInstance().getId())
                .isEqualTo(failedExecution.getJobInstance().getId());
        StepExecution restartedGeneration = step(restartedExecution, DAILY_NOTIFICATION_GENERATION_STEP_NAME);
        assertThat(restartedGeneration.getReadCount()).isEqualTo(10);
        assertThat(restartedGeneration.getFilterCount()).isEqualTo(7);
        assertThat(restartedGeneration.getWriteCount()).isEqualTo(3);
        assertThat(restartedGeneration.getWriteSkipCount()).isZero();
        verify(notificationGenerator, times(3)).createPrepared(any(PreparedDailyNotificationUser.class));
        assertSentUsers(userIds);
        assertThat(attemptedTokens).containsExactlyInAnyOrderElementsOf(tokensFor(userIds));
        assertThat(step(restartedExecution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME)
                        .getWriteCount())
                .isEqualTo(3);
    }

    private List<Long> saveTenUsers(LocalDate date) {
        List<Long> userIds = new ArrayList<>();
        for (int index = 1; index <= 10; index++) {
            User user = userRepository.save(UserFixture.builder()
                    .email("chunk-" + index + "@example.com")
                    .phone("010-3000-" + String.format("%04d", index))
                    .userStatus(UserStatus.ONBOARDED)
                    .notifyDue(true)
                    .notifyOverdue(false)
                    .notifyContractExpiry(false)
                    .build());
            Long userId = user.getUserId();
            userIds.add(userId);
            Room room = roomRepository.save(RoomFixture.builder()
                    .userId(userId)
                    .propertyId(userId)
                    .name("chunk-" + index)
                    .build());
            tenantRepository.save(TenantFixture.builder()
                    .userId(userId)
                    .propertyId(userId)
                    .roomId(room.getRoomId())
                    .name("chunk 임차인 " + index)
                    .paymentDay(date.getDayOfMonth())
                    .startDate(date.minusMonths(1))
                    .notifyEnabled(true)
                    .build());
            fcmTokenRepository.save(FcmTokenFixture.builder()
                    .userId(userId)
                    .value("chunk-token-" + userId)
                    .build());
        }
        return userIds;
    }

    private void assertSentUsers(List<Long> userIds) {
        assertThat(notificationRepository.findAll())
                .extracting(Notification::getUserId)
                .containsExactlyInAnyOrderElementsOf(userIds);
        assertThat(outboxRepository.findAll())
                .extracting(NotificationOutboxEvent::getUserId)
                .containsExactlyInAnyOrderElementsOf(userIds);
        assertThat(outboxRepository.findAll()).allSatisfy(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
            assertThat(outbox.getAttempts()).isEqualTo(1);
        });
    }

    private List<String> tokensFor(List<Long> userIds) {
        return userIds.stream().map(userId -> "chunk-token-" + userId).toList();
    }

    private JobExecution awaitTerminalExecution(LocalDate date, Long previousExecutionId) throws InterruptedException {
        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate(TARGET_DATE_PARAMETER, date)
                .toJobParameters();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        JobExecution execution;
        do {
            execution = jobRepository.getLastJobExecution(DAILY_NOTIFICATION_JOB_NAME, parameters);
            if (execution != null
                    && (previousExecutionId == null || execution.getId() != previousExecutionId)
                    && (execution.getStatus() == BatchStatus.FAILED || execution.getStatus() == BatchStatus.COMPLETED)
                    && batchTaskExecutor.getActiveCount() == 0) {
                return execution;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("10초 안에 새 일일 알림 실행이 종료되어야 한다: " + execution);
    }

    private static StepExecution step(JobExecution execution, String name) {
        return execution.getStepExecutions().stream()
                .filter(step -> name.equals(step.getStepName()))
                .findFirst()
                .orElseThrow();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaAuditing
    @EnableJpaRepositories(basePackages = "com.landy")
    @EntityScan(basePackages = "com.landy")
    @Import({
        BatchExecutorConfig.class,
        BatchInfrastructureConfig.class,
        DateBasedBatchJobLauncher.class,
        BatchJobOutcomeListener.class,
        DailyNotificationJobConfig.class,
        DailyNotificationGenerator.class,
        DailyNotificationReader.class,
        DailyNotificationAppender.class,
        NotificationOutboxWriter.class,
        NotificationOutboxRecorder.class,
        NotificationDispatchService.class,
        NotificationOutboxDispatcher.class,
        TenantBillingDataLoader.class,
        DefaultPaymentRuleEngine.class,
        PaymentAllocationPolicy.class,
        BillingNotificationPolicy.class,
        RoomNameResolver.class,
        ActiveRoomNameReader.class
    })
    static class TestApplication {

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        BatchLaunchLock batchLaunchLock() {
            return (lockKey, launch) -> launch.run();
        }

        @Bean
        Clock clock() {
            ZoneId zone = ZoneId.of("Asia/Seoul");
            return Clock.fixed(FAILURE_DATE.atTime(9, 0).atZone(zone).toInstant(), zone);
        }
    }
}
