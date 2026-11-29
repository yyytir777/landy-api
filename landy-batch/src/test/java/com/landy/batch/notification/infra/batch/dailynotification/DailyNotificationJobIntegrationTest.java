package com.landy.batch.notification.infra.batch.dailynotification;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_GENERATION_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_JOB_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.TARGET_DATE_PARAMETER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManagerFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.AbstractJob;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.job.parameters.JobParametersValidator;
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
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.landy.batch.global.config.BatchExecutorConfig;
import com.landy.batch.global.config.BatchInfrastructureConfig;
import com.landy.batch.global.infra.batch.launch.BatchLaunchLock;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.application.send.NotificationDispatchService;
import com.landy.batch.notification.implementation.policy.BillingNotificationDecision;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.DispatchSummary;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.user.domain.entity.User;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        classes = DailyNotificationJobIntegrationTest.TestApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:daily-notification-batch;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:org/springframework/batch/core/schema-h2.sql",
            "notification.schedule.user-page-size=2",
            "notification.schedule.chunk-size=10"
        })
class DailyNotificationJobIntegrationTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 8, 31);
    private static final LocalDate MIXED_FAILURE_DATE = LocalDate.of(2026, 9, 4);
    private static final LocalDate EXECUTIONLESS_INSTANCE_DATE = LocalDate.of(2026, 9, 5);
    private static final LocalDate READER_FILTER_DATE = LocalDate.of(2026, 9, 6);
    private static final LocalDate PARKING_READER_FILTER_DATE = LocalDate.of(2026, 9, 7);
    private static final LocalDate MULTI_USER_CHUNK_DATE = LocalDate.of(2026, 9, 8);
    private static final LocalDate DISPATCH_FAILURE_DATE = LocalDate.of(2026, 9, 9);
    private static final LocalDate EXHAUSTED_OUTBOX_DATE = LocalDate.of(2026, 9, 14);
    private static final LocalDate PREPARATION_FAILURE_DATE = LocalDate.of(2026, 9, 10);
    private static final LocalDate READER_QUERY_FAILURE_DATE = LocalDate.of(2026, 9, 13);

    @Autowired
    private DateBasedBatchJobLauncher launcher;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    @Qualifier(DAILY_NOTIFICATION_JOB_NAME) private Job notificationJob;

    @MockitoBean
    private DailyNotificationGenerator notificationGenerator;

    @MockitoBean
    private NotificationDispatchService notificationDispatchService;

    @BeforeEach
    void clearTenantCandidates() {
        jdbcTemplate.update("delete from tenants");
        jdbcTemplate.update("delete from users");
        given(notificationGenerator.prepareForUser(anyLong(), any(LocalDate.class)))
                .willAnswer(invocation -> prepared(invocation.getArgument(0), invocation.getArgument(1)));
        given(notificationDispatchService.dispatchReadyUntilDrained(100))
                .willReturn(new DispatchSummary(0, DispatchResult.empty()));
    }

    @Test
    void dispatchesSevenUsersWhenThreeProcessorsThrowAndReplaysTheFailedDate(CapturedOutput output) throws Exception {
        insertCandidates(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
        given(notificationGenerator.prepareForUser(2L, PREPARATION_FAILURE_DATE))
                .willThrow(new IllegalStateException("unexpected processing failure"));
        given(notificationGenerator.prepareForUser(5L, PREPARATION_FAILURE_DATE))
                .willThrow(new DataIntegrityViolationException("invalid preparation query data"));
        given(notificationGenerator.prepareForUser(8L, PREPARATION_FAILURE_DATE))
                .willThrow(new DataAccessResourceFailureException("connection lost"));
        given(notificationDispatchService.dispatchReadyUntilDrained(100))
                .willReturn(new DispatchSummary(7, new DispatchResult(7, 0, 0, 0)));

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, PREPARATION_FAILURE_DATE);
        JobExecution execution = awaitTerminalExecution(PREPARATION_FAILURE_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
        StepExecution generation = stepExecution(execution, DAILY_NOTIFICATION_GENERATION_STEP_NAME);
        assertThat(generation.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(generation.getReadCount()).isEqualTo(10);
        // processor가 직접 잡으므로 Batch skip은 없다. 준비 실패한 사용자도 결과 객체로 writer까지 온다.
        assertThat(generation.getProcessSkipCount()).isZero();
        assertThat(generation.getWriteCount()).isEqualTo(10);
        assertThat(generation.getCommitCount()).isEqualTo(1);
        assertThat(generation.getExitStatus().getExitDescription())
                .contains("failedUsers=3", "preparationFailedUsers=3", "writeFailedUsers=0");
        assertThat(stepExecution(execution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME)
                        .getWriteCount())
                .isEqualTo(7);
        for (long userId = 1; userId <= 10; userId++) {
            verify(notificationGenerator).prepareForUser(userId, PREPARATION_FAILURE_DATE);
        }
        ArgumentCaptor<PreparedDailyNotificationUser> written =
                ArgumentCaptor.forClass(PreparedDailyNotificationUser.class);
        verify(notificationGenerator, times(10)).createPrepared(written.capture());
        assertThat(written.getAllValues())
                .filteredOn(prepared -> !prepared.preparationFailed())
                .extracting(PreparedDailyNotificationUser::userId)
                .containsExactly(1L, 3L, 4L, 6L, 7L, 9L, 10L);
        assertThat(output)
                .contains(
                        "Batch 실행 비정상 종료", "failedUsers=3", "preparationFailedUsers=3", "failedUserIdSample=[2, 5, 8]");

        for (long userId : new long[] {2L, 5L, 8L}) {
            doReturn(prepared(userId, PREPARATION_FAILURE_DATE))
                    .when(notificationGenerator)
                    .prepareForUser(userId, PREPARATION_FAILURE_DATE);
        }
        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, PREPARATION_FAILURE_DATE);

        JobExecution replay = awaitTerminalExecution(PREPARATION_FAILURE_DATE);
        for (long userId : new long[] {2L, 5L, 8L}) {
            verify(notificationGenerator).createPrepared(prepared(userId, PREPARATION_FAILURE_DATE));
        }
        assertThat(replay.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(stepExecution(replay, DAILY_NOTIFICATION_GENERATION_STEP_NAME)
                        .getProcessSkipCount())
                .isZero();
        verify(notificationDispatchService, timeout(2_000).times(2)).dispatchReadyUntilDrained(100);
    }

    @Test
    void failsAndReportsReaderPageQueryErrorsWithoutSkippingAnUnknownUser(CapturedOutput output) throws Exception {
        insertCandidates(1L, 2L);
        jdbcTemplate.execute("ALTER TABLE tenants RENAME COLUMN notify_enabled TO unavailable_notify_enabled");
        try {
            launcher.launch(DAILY_NOTIFICATION_JOB_NAME, READER_QUERY_FAILURE_DATE);
            JobExecution execution = awaitTerminalExecution(READER_QUERY_FAILURE_DATE);

            assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
            StepExecution generation = stepExecution(execution, DAILY_NOTIFICATION_GENERATION_STEP_NAME);
            assertThat(generation.getStatus()).isEqualTo(BatchStatus.FAILED);
            assertThat(generation.getReadSkipCount()).isZero();
            assertThat(execution.getStepExecutions())
                    .noneMatch(step -> DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME.equals(step.getStepName()));
            verifyNoInteractions(notificationGenerator, notificationDispatchService);
            // skip 정책이 없으므로 reader 예외가 그대로 Step을 중단시킨다. 건너뛴 사용자는 없다.
            assertThat(output).contains("Batch 실행 비정상 종료");
        } finally {
            jdbcTemplate.execute("ALTER TABLE tenants RENAME COLUMN unavailable_notify_enabled TO notify_enabled");
        }
    }

    @Test
    void completesWhenThisRunFailedNothingEvenIfOutboxesRemain(CapturedOutput output) throws Exception {
        // 재시도 시각을 기다리거나 한도를 소진한 행이 남아 있어도, 이번 실행이 실패시킨 건은 없다.
        // 09:00에 그것을 실패로 세면 09:10이 처리할 몫으로 운영 알림이 나간다.
        // 잔여 판정은 발송 창이 닫힌 뒤 dailyDispatchAuditJob이 한 번만 한다.
        given(notificationDispatchService.dispatchReadyUntilDrained(100))
                .willReturn(new DispatchSummary(0, DispatchResult.empty()));

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, EXHAUSTED_OUTBOX_DATE);
        JobExecution execution = awaitTerminalExecution(EXHAUSTED_OUTBOX_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        verify(notificationDispatchService).dispatchReadyUntilDrained(100);
        assertThat(output).doesNotContain("Batch 실행 비정상 종료");
    }

    @Test
    void reportsDispatchFailuresAfterProcessingSuccessfulOutboxesAndCanReplay(CapturedOutput output) throws Exception {
        given(notificationDispatchService.dispatchReadyUntilDrained(100))
                .willReturn(
                        new DispatchSummary(10, new DispatchResult(7, 3, 0, 0)),
                        new DispatchSummary(3, new DispatchResult(3, 0, 0, 0)));

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, DISPATCH_FAILURE_DATE);
        JobExecution failedExecution = awaitTerminalExecution(DISPATCH_FAILURE_DATE);

        assertThat(failedExecution.getStatus()).isEqualTo(BatchStatus.FAILED);
        StepExecution dispatch = stepExecution(failedExecution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME);
        assertThat(dispatch.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(dispatch.getWriteCount()).isEqualTo(10);
        assertThat(dispatch.getExitStatus().getExitCode())
                .isEqualTo(DailyNotificationOutboxDispatchTasklet.COMPLETED_WITH_DISPATCH_FAILURES);
        assertThat(dispatch.getExitStatus().getExitDescription()).contains("failedOutboxes=3");
        assertThat(output).contains("Batch 실행 비정상 종료", "failedOutboxes=3");

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, DISPATCH_FAILURE_DATE);

        assertThat(awaitTerminalExecution(DISPATCH_FAILURE_DATE).getStatus()).isEqualTo(BatchStatus.COMPLETED);
        verify(notificationDispatchService, times(2)).dispatchReadyUntilDrained(100);
    }

    @Test
    void clearsPartialPreparationFailureCountsOnReplay() throws Exception {
        insertCandidates(1L, 2L);
        given(notificationGenerator.prepareForUser(1L, MIXED_FAILURE_DATE))
                .willReturn(
                        PreparedDailyNotificationUser.failed(1L, MIXED_FAILURE_DATE), prepared(1L, MIXED_FAILURE_DATE));
        given(notificationGenerator.prepareForUser(2L, MIXED_FAILURE_DATE))
                .willThrow(new DataAccessResourceFailureException("connection lost"))
                .willReturn(prepared(2L, MIXED_FAILURE_DATE));

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, MIXED_FAILURE_DATE);
        JobExecution failedExecution = awaitTerminalExecution(MIXED_FAILURE_DATE);
        assertThat(failedExecution.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(failedExecution.getExitStatus().getExitCode()).isEqualTo(ExitStatus.FAILED.getExitCode());
        StepExecution generation = stepExecution(failedExecution, DAILY_NOTIFICATION_GENERATION_STEP_NAME);
        assertThat(generation.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(generation.getProcessSkipCount()).isZero();
        assertThat(generation.getExitStatus().getExitDescription())
                .contains("failedUsers=2", "preparationFailedUsers=2", "writeFailedUsers=0");
        assertThat(stepExecution(failedExecution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME)
                        .getStatus())
                .isEqualTo(BatchStatus.COMPLETED);

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, MIXED_FAILURE_DATE);
        assertThat(awaitTerminalExecution(MIXED_FAILURE_DATE).getStatus()).isEqualTo(BatchStatus.COMPLETED);

        verify(notificationGenerator, times(2)).prepareForUser(1L, MIXED_FAILURE_DATE);
        verify(notificationGenerator, times(2)).prepareForUser(2L, MIXED_FAILURE_DATE);
        verify(notificationDispatchService, timeout(2_000).times(2)).dispatchReadyUntilDrained(100);
    }

    @Test
    void removesExecutionlessInstanceLeftByInterruptedFreshStart() throws Exception {
        JobParameters parameters = targetDateParameters(EXECUTIONLESS_INSTANCE_DATE);
        JobInstance orphan = jobRepository.createJobInstance(DAILY_NOTIFICATION_JOB_NAME, parameters);

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, EXECUTIONLESS_INSTANCE_DATE);

        assertThat(awaitTerminalExecution(EXECUTIONLESS_INSTANCE_DATE).getStatus())
                .isEqualTo(BatchStatus.COMPLETED);
        assertThat(jobRepository.getJobInstance(orphan.getId())).isNull();
        JobInstance replacement = jobRepository.getJobInstance(DAILY_NOTIFICATION_JOB_NAME, parameters);
        assertThat(replacement).isNotNull();
        assertThat(replacement.getId()).isNotEqualTo(orphan.getId());
        assertThat(jobRepository.getJobExecutions(replacement)).hasSize(1);
    }

    @Test
    void readsUsersWithAnyEnabledScheduleAndAnActiveNotificationEnabledTenant() throws Exception {
        insertCandidate(1L, true, false);
        insertCandidate(1L, true, false);
        insertCandidate(2L, false, false);
        insertCandidate(3L, true, true);
        insertCandidate(4L, true, false);
        insertCandidate(5L, true, false);
        updateUser(5L, false, false, false, false);
        insertCandidate(6L, true, false);
        updateUser(6L, true, true, true, true);
        insertCandidate(7L, true, false);
        updateUser(7L, false, false, true, false);
        given(notificationGenerator.prepareForUser(1L, READER_FILTER_DATE))
                .willReturn(prepared(1L, READER_FILTER_DATE));
        given(notificationGenerator.prepareForUser(4L, READER_FILTER_DATE))
                .willReturn(prepared(4L, READER_FILTER_DATE));
        given(notificationGenerator.prepareForUser(7L, READER_FILTER_DATE))
                .willReturn(prepared(7L, READER_FILTER_DATE));

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, READER_FILTER_DATE);

        JobExecution execution = awaitTerminalExecution(READER_FILTER_DATE);
        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(stepExecution(execution, DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME)
                        .getStatus())
                .isEqualTo(BatchStatus.COMPLETED);
        verify(notificationGenerator).prepareForUser(1L, READER_FILTER_DATE);
        verify(notificationGenerator).prepareForUser(4L, READER_FILTER_DATE);
        verify(notificationGenerator).prepareForUser(7L, READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(2L, READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(3L, READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(5L, READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(6L, READER_FILTER_DATE);
    }

    @Test
    void readsUserWithOnlyActiveParkingContractWithoutFeatureConfiguration() throws Exception {
        insertParkingCandidate(8L);
        insertParkingCandidate(9L);
        jdbcTemplate.update("update tenants set notify_enabled = false where user_id = ?", 9L);
        insertParkingCandidate(10L);
        jdbcTemplate.update("update tenants set deleted_at = ? where user_id = ?", LocalDateTime.now(), 10L);
        insertParkingCandidate(11L);
        updateUser(11L, false, false, false, false);
        insertParkingCandidate(12L);
        updateUser(12L, true, true, true, true);
        given(notificationGenerator.prepareForUser(8L, PARKING_READER_FILTER_DATE))
                .willReturn(prepared(8L, PARKING_READER_FILTER_DATE));

        launcher.launch(DAILY_NOTIFICATION_JOB_NAME, PARKING_READER_FILTER_DATE);

        assertThat(awaitTerminalExecution(PARKING_READER_FILTER_DATE).getStatus())
                .isEqualTo(BatchStatus.COMPLETED);
        verify(notificationGenerator).prepareForUser(8L, PARKING_READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(9L, PARKING_READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(10L, PARKING_READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(11L, PARKING_READER_FILTER_DATE);
        verify(notificationGenerator, never()).prepareForUser(12L, PARKING_READER_FILTER_DATE);
    }

    @Test
    void rejectsLaunchWithoutTargetDateParameter() {
        JobParametersValidator validator = ((AbstractJob) notificationJob).getJobParametersValidator();

        assertThatThrownBy(() -> validator.validate(new JobParameters()))
                .isInstanceOf(InvalidJobParametersException.class)
                .hasMessageContaining(TARGET_DATE_PARAMETER);
    }

    @Test
    void rejectsNonPositiveUserPageSize() {
        assertThatThrownBy(() -> new DailyNotificationUserIdReader(entityManagerFactory, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("notification.schedule.user-page-size는 양수여야 합니다.");
    }

    private static PreparedDailyNotificationUser prepared(Long userId, LocalDate targetDate) {
        return new PreparedDailyNotificationUser(
                userId,
                targetDate,
                Map.of(
                        userId,
                        List.of(new BillingNotificationDecision(NotificationType.DUE, targetDate, 0, "납부일", "납부일 알림"))),
                false);
    }

    private static StepExecution stepExecution(JobExecution execution, String stepName) {
        return execution.getStepExecutions().stream()
                .filter(step -> stepName.equals(step.getStepName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(stepName + " Step 실행을 찾을 수 없습니다."));
    }

    private void insertCandidates(Long... userIds) {
        for (Long userId : userIds) {
            insertCandidate(userId, true, false);
        }
    }

    private void insertCandidate(Long userId, boolean notifyEnabled, boolean deleted) {
        LocalDateTime now = LocalDateTime.now();
        Long userCount =
                jdbcTemplate.queryForObject("select count(*) from users where user_id = ?", Long.class, userId);
        if (userCount == 0L) {
            jdbcTemplate.update(
                    """
                    insert into users (
                        user_id, provider, email, user_status,
                        notify_due, notify_overdue, notify_contract_expiry,
                        created_at, updated_at, deleted_at
                    ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    userId,
                    "KAKAO",
                    "user-" + userId + "@example.com",
                    "ONBOARDED",
                    true,
                    true,
                    true,
                    now,
                    now,
                    null);
        }
        jdbcTemplate.update(
                """
                insert into tenants (
                    user_id, property_id, room_id, name, phone,
                    rent_price, maintenance_fee, deposit_amount, payment_day,
                    billing_timing, rent_billing_cycle, start_date, end_date,
                    notify_enabled, created_at, updated_at, deleted_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                userId,
                userId,
                userId,
                "tenant-" + userId,
                "01000000000",
                1_000L,
                0L,
                0L,
                1,
                "PREPAID",
                "MONTHLY",
                LocalDate.of(2026, 1, 1),
                null,
                notifyEnabled,
                now,
                now,
                deleted ? now : null);
    }

    private void updateUser(
            Long userId, boolean notifyDue, boolean notifyOverdue, boolean notifyContractExpiry, boolean deleted) {
        jdbcTemplate.update(
                """
                update users
                set notify_due = ?, notify_overdue = ?, notify_contract_expiry = ?, deleted_at = ?
                where user_id = ?
                """, notifyDue, notifyOverdue, notifyContractExpiry, deleted ? LocalDateTime.now() : null, userId);
    }

    private void insertParkingCandidate(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                insert into users (
                    user_id, provider, email, user_status,
                    notify_due, notify_overdue, notify_contract_expiry,
                    created_at, updated_at
                ) values (?, 'KAKAO', ?, 'ONBOARDED', true, true, true, ?, ?)
                """, userId, "parking-user-" + userId + "@example.com", now, now);
        jdbcTemplate.update("""
                insert into tenants (
                    user_id, property_id, room_id, name, phone, rent_price, maintenance_fee, deposit_amount, payment_day,
                    rent_billing_cycle, billing_timing,
                    contract_type, parking_enabled, start_date, notify_enabled, created_at, updated_at
                ) values (?, ?, ?, '주차 이용자', '010-1234-5678', 100000, 0, 0, 5,
                    'MONTHLY', 'PREPAID', 'PARKING', true, ?, true, ?, ?)
                """, userId, userId, userId, LocalDate.of(2026, 1, 1), now, now);
    }

    private JobExecution awaitTerminalExecution(LocalDate targetDate) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        JobExecution execution;
        do {
            execution =
                    jobRepository.getLastJobExecution(DAILY_NOTIFICATION_JOB_NAME, targetDateParameters(targetDate));
            if (execution != null
                    && (execution.getStatus() == BatchStatus.FAILED
                            || execution.getStatus() == BatchStatus.COMPLETED)) {
                return execution;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);

        assertThat(execution)
                .as("5초 안에 일일 알림 Batch가 종료되어야 한다")
                .isNotNull()
                .extracting(JobExecution::getStatus)
                .isIn(BatchStatus.FAILED, BatchStatus.COMPLETED);
        return execution;
    }

    private JobParameters targetDateParameters() {
        return targetDateParameters(TARGET_DATE);
    }

    private JobParameters targetDateParameters(LocalDate targetDate) {
        return new JobParametersBuilder()
                .addLocalDate(TARGET_DATE_PARAMETER, targetDate)
                .toJobParameters();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = {Tenant.class, User.class})
    @Import({
        BatchExecutorConfig.class,
        BatchInfrastructureConfig.class,
        DateBasedBatchJobLauncher.class,
        BatchJobOutcomeListener.class,
        DailyNotificationJobConfig.class
    })
    static class TestApplication {

        @Bean
        BatchLaunchLock batchLaunchLock() {
            return (lockKey, launch) -> launch.run();
        }

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
