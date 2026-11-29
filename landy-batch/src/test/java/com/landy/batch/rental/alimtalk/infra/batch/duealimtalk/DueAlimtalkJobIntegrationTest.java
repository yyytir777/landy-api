package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkJobConfig.DUE_ALIMTALK_JOB_NAME;
import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkJobConfig.TARGET_DATE_PARAMETER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.landy.batch.global.config.BatchExecutorConfig;
import com.landy.batch.global.config.BatchInfrastructureConfig;
import com.landy.batch.global.infra.batch.launch.BatchLaunchLock;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.rental.alimtalk.application.DueAlimtalkGenerator;
import com.landy.batch.rental.alimtalk.application.DueAlimtalkOutboxDispatcher;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkCandidate;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkDispatchResult;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;
import com.landy.core.global.config.JpaConfig;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkOutboxEventRepository;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.user.domain.entity.User;

/**
 * Job 배선을 실제로 기동해 검증한다.
 *
 * <p>sender 단위 테스트만으로는 Step·reader·writer 배선 결함을 잡지 못한다. 실제로 chunk 트랜잭션 설정 하나 때문에
 * 임대인 한 명만 처리하고 매 실행 실패하던 결함이 그 공백으로 통과했다.
 */
@SpringBootTest(
        classes = DueAlimtalkJobIntegrationTest.TestApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:due-alimtalk-batch;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:org/springframework/batch/core/schema-h2.sql",
            "alimtalk.schedule.user-page-size=2",
            "alimtalk.schedule.chunk-size=10"
        })
class DueAlimtalkJobIntegrationTest {

    // Job 인스턴스는 targetDate로 식별된다. 시나리오마다 날짜를 달리해야 이전 시나리오의 실행을 재사용하지 않는다.
    private static final LocalDate ALL_CANDIDATES_DATE = LocalDate.of(2026, 9, 5);
    private static final LocalDate READER_FILTER_DATE = LocalDate.of(2026, 9, 6);
    private static final LocalDate USER_FAILURE_DATE = LocalDate.of(2026, 9, 7);
    private static final LocalDate ACCOUNT_GATE_DATE = LocalDate.of(2026, 9, 8);
    private static final LocalDate PARTIAL_GENERATION_DATE = LocalDate.of(2026, 9, 9);

    @Autowired
    private DateBasedBatchJobLauncher launcher;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private DueAlimtalkGenerator dueAlimtalkGenerator;

    @MockitoBean
    private DueAlimtalkOutboxDispatcher dueAlimtalkOutboxDispatcher;

    @Autowired
    private AlimtalkRecorder alimtalkRecorder;

    @Autowired
    private AlimtalkRepository alimtalkRepository;

    @Autowired
    private AlimtalkOutboxEventRepository alimtalkOutboxRepository;

    @BeforeEach
    void clearCandidates() {
        jdbcTemplate.update("delete from usage_reservations");
        jdbcTemplate.update("delete from usage_allowances");
        alimtalkOutboxRepository.deleteAll();
        alimtalkRepository.deleteAll();
        jdbcTemplate.update("delete from tenants");
        jdbcTemplate.update("delete from users");
        given(dueAlimtalkGenerator.prepareForUser(anyLong(), any()))
                .willAnswer(invocation ->
                        PreparedDueAlimtalkUser.empty(invocation.getArgument(0), invocation.getArgument(1)));
        given(dueAlimtalkGenerator.createPrepared(any())).willReturn(new DueAlimtalkGenerationResult(1, 0, 0));
        given(dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(any(), anyInt()))
                .willReturn(new DueAlimtalkDispatchResult(0, 0, 0, 0));
    }

    @Test
    @DisplayName("설정을 켠 임대인을 한 명도 빠뜨리지 않고 처리한다")
    void processesEveryCandidateUser() throws Exception {
        saveCandidate(1L, true);
        saveCandidate(2L, true);
        saveCandidate(3L, true);

        launcher.launch(DUE_ALIMTALK_JOB_NAME, ALL_CANDIDATES_DATE);
        JobExecution execution = awaitTerminalExecution(ALL_CANDIDATES_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        StepExecution step = generationStep(execution);
        assertThat(step.getReadCount()).isEqualTo(3);
        assertThat(step.getWriteCount()).isEqualTo(3);
        verify(dueAlimtalkGenerator).prepareForUser(1L, ALL_CANDIDATES_DATE);
        verify(dueAlimtalkGenerator).prepareForUser(2L, ALL_CANDIDATES_DATE);
        verify(dueAlimtalkGenerator).prepareForUser(3L, ALL_CANDIDATES_DATE);
    }

    @Test
    @DisplayName("수신 설정을 켠 세입자가 없는 임대인은 대상에서 빠진다")
    void skipsUsersWithoutEnabledTenants() throws Exception {
        saveCandidate(1L, true);
        saveCandidate(2L, false);

        launcher.launch(DUE_ALIMTALK_JOB_NAME, READER_FILTER_DATE);
        JobExecution execution = awaitTerminalExecution(READER_FILTER_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(generationStep(execution).getReadCount()).isEqualTo(1);
        verify(dueAlimtalkGenerator).prepareForUser(1L, READER_FILTER_DATE);
    }

    @Test
    @DisplayName("계정 알림톡을 끈 임대인은 대상에서 빠진다")
    void skipsUsersWithAlimtalkDisabled() throws Exception {
        saveCandidate(1L, false, true);
        saveCandidate(2L, true, true);

        launcher.launch(DUE_ALIMTALK_JOB_NAME, ACCOUNT_GATE_DATE);
        JobExecution execution = awaitTerminalExecution(ACCOUNT_GATE_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        StepExecution step = generationStep(execution);
        assertThat(step.getReadCount()).isEqualTo(1);
        verify(dueAlimtalkGenerator).prepareForUser(2L, ACCOUNT_GATE_DATE);
        verify(dueAlimtalkGenerator, never()).prepareForUser(1L, ACCOUNT_GATE_DATE);
    }

    @Test
    @DisplayName("임대인 한 명이 실패해도 나머지를 처리하고 Job은 실패로 남아 재시작 대상이 된다")
    void isolatesUserFailureAndLeavesJobFailed() throws Exception {
        saveCandidate(1L, true);
        saveCandidate(2L, true);
        willThrow(new IllegalStateException("호실 정합성 오류"))
                .given(dueAlimtalkGenerator)
                .prepareForUser(eq(1L), eq(USER_FAILURE_DATE));

        launcher.launch(DUE_ALIMTALK_JOB_NAME, USER_FAILURE_DATE);
        JobExecution execution = awaitTerminalExecution(USER_FAILURE_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(generationStep(execution).getReadCount()).isEqualTo(2);
        verify(dueAlimtalkGenerator).prepareForUser(2L, USER_FAILURE_DATE);

        willReturn(PreparedDueAlimtalkUser.empty(1L, USER_FAILURE_DATE))
                .given(dueAlimtalkGenerator)
                .prepareForUser(1L, USER_FAILURE_DATE);
        launcher.launch(DUE_ALIMTALK_JOB_NAME, USER_FAILURE_DATE);
        JobExecution restarted = awaitTerminalExecution(USER_FAILURE_DATE, execution.getId());

        assertThat(restarted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(restarted.getJobInstance().getId())
                .isEqualTo(execution.getJobInstance().getId());
        assertThat(restarted.getStepExecutions()).hasSize(2);
        assertThat(generationStep(restarted).getReadCount()).isEqualTo(2);
        verify(dueAlimtalkGenerator, times(2)).prepareForUser(2L, USER_FAILURE_DATE);
        verify(dueAlimtalkOutboxDispatcher, times(2)).dispatchReadyUntilDrained(USER_FAILURE_DATE, 100);
    }

    @Test
    @DisplayName("10명 중 3명의 저장이 실패해도 커밋된 7건은 다음 Step에서 발송하고 Job은 실패로 남긴다")
    void dispatchesCommittedOutboxesAfterPartialGenerationFailure() throws Exception {
        for (long userId = 1; userId <= 10; userId++) {
            saveCandidate(userId, true);
        }
        Set<Long> failedUserIds = Set.of(3L, 6L, 9L);
        given(dueAlimtalkGenerator.prepareForUser(anyLong(), eq(PARTIAL_GENERATION_DATE)))
                .willAnswer(invocation -> {
                    Long userId = invocation.getArgument(0);
                    return new PreparedDueAlimtalkUser(
                            userId,
                            PARTIAL_GENERATION_DATE,
                            List.of(new DueAlimtalkCandidate(
                                    userId, YearMonth.from(PARTIAL_GENERATION_DATE), 1_000_000L)),
                            0,
                            0);
                });
        given(dueAlimtalkGenerator.createPrepared(any())).willAnswer(invocation -> {
            PreparedDueAlimtalkUser prepared = invocation.getArgument(0);
            verify(dueAlimtalkOutboxDispatcher, never()).dispatchReadyUntilDrained(any(), anyInt());
            if (failedUserIds.contains(prepared.userId())) {
                return new DueAlimtalkGenerationResult(0, 1, 0);
            }
            alimtalkRecorder.recordRequest(Alimtalk.toTenant(
                    prepared.userId(),
                    prepared.userId(),
                    AlimtalkType.DUE,
                    AlimtalkTrigger.SCHEDULED,
                    YearMonth.from(PARTIAL_GENERATION_DATE),
                    PARTIAL_GENERATION_DATE,
                    1_000_000L));
            return new DueAlimtalkGenerationResult(1, 0, 0);
        });
        given(dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(eq(PARTIAL_GENERATION_DATE), anyInt()))
                .willAnswer(invocation -> {
                    // 새 트랜잭션의 조회에서 7건 모두 보이므로 생성 Step이 저장을 끝내고 커밋한 후 발송한다.
                    var outboxes = alimtalkOutboxRepository.findAll();
                    assertThat(outboxes)
                            .hasSize(7)
                            .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.READY));
                    for (AlimtalkOutboxEvent outbox : outboxes) {
                        Long outboxId = outbox.getAlimtalkOutboxEventId();
                        alimtalkRecorder.markSubmitted(outboxId, YearMonth.from(PARTIAL_GENERATION_DATE), 1_000_000L);
                        alimtalkRecorder.finish(
                                outboxId, new AlimtalkSubmission(AlimtalkStatus.SENT, "msg-" + outboxId, null));
                    }
                    return new DueAlimtalkDispatchResult(7, 7, 0, 0);
                });

        launcher.launch(DUE_ALIMTALK_JOB_NAME, PARTIAL_GENERATION_DATE);
        JobExecution execution = awaitTerminalExecution(PARTIAL_GENERATION_DATE);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(execution.getStepExecutions()).hasSize(2);
        assertThat(generationStep(execution).getReadCount()).isEqualTo(10);
        assertThat(generationStep(execution).getExitStatus().getExitDescription())
                .contains("recordFailures=3", "created=7");
        StepExecution dispatch = dispatchStep(execution);
        assertThat(dispatch.getWriteCount()).isEqualTo(7);
        assertThat(dispatch.getExitStatus().getExitDescription()).contains("recordFailures=3");
        assertThat(alimtalkOutboxRepository.findAll())
                .hasSize(7)
                .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(AlimtalkStatus.SENT));
    }

    @Test
    @DisplayName("이번 실행의 발송 실패는 별도 정리 Step 없이 Job 실패로 남긴다")
    void leavesJobFailedWhenDispatchHasFailures() throws Exception {
        LocalDate targetDate = LocalDate.of(2026, 9, 10);
        given(dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(eq(targetDate), anyInt()))
                .willReturn(new DueAlimtalkDispatchResult(5, 3, 1, 1));

        launcher.launch(DUE_ALIMTALK_JOB_NAME, targetDate);
        JobExecution execution = awaitTerminalExecution(targetDate);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(execution.getStepExecutions()).hasSize(2);
        assertThat(dispatchStep(execution).getExitStatus().getExitDescription())
                .contains("dispatchFailures=1", "skipped=1");
    }

    @Test
    @DisplayName("발송 대상 조회 자체가 실패하면 발송 Step과 Job을 중단한다")
    void stopsWhenDispatchQueryFails() throws Exception {
        LocalDate targetDate = LocalDate.of(2026, 9, 11);
        given(dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(eq(targetDate), anyInt()))
                .willThrow(new IllegalStateException("DB 조회 실패"));

        launcher.launch(DUE_ALIMTALK_JOB_NAME, targetDate);
        JobExecution execution = awaitTerminalExecution(targetDate);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(dispatchStep(execution).getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(generationStep(execution).getStatus()).isEqualTo(BatchStatus.COMPLETED);
    }

    private StepExecution generationStep(JobExecution execution) {
        return execution.getStepExecutions().stream()
                .filter(step -> DueAlimtalkJobConfig.DUE_ALIMTALK_GENERATION_STEP_NAME.equals(step.getStepName()))
                .findFirst()
                .orElseThrow();
    }

    private StepExecution dispatchStep(JobExecution execution) {
        return execution.getStepExecutions().stream()
                .filter(step -> DueAlimtalkJobConfig.DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME.equals(step.getStepName()))
                .findFirst()
                .orElseThrow();
    }

    private JobExecution awaitTerminalExecution(LocalDate targetDate) throws InterruptedException {
        return awaitTerminalExecution(targetDate, null);
    }

    private JobExecution awaitTerminalExecution(LocalDate targetDate, Long previousExecutionId)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        JobExecution execution;
        do {
            execution = jobRepository.getLastJobExecution(DUE_ALIMTALK_JOB_NAME, parameters(targetDate));
            if (execution != null
                    && (previousExecutionId == null || execution.getId() != previousExecutionId)
                    && (execution.getStatus() == BatchStatus.COMPLETED
                            || execution.getStatus() == BatchStatus.FAILED)) {
                return execution;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Job이 종료 상태에 도달하지 않았습니다: " + execution);
    }

    private JobParameters parameters(LocalDate targetDate) {
        return new JobParametersBuilder()
                .addLocalDate(TARGET_DATE_PARAMETER, targetDate)
                .toJobParameters();
    }

    private void saveCandidate(long userId, boolean dueAlimtalkEnabled) {
        saveCandidate(userId, true, dueAlimtalkEnabled);
    }

    private void saveCandidate(long userId, boolean alimtalkEnabled, boolean dueAlimtalkEnabled) {
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                insert into users (
                    user_id, provider, email, user_status,
                    notify_due, notify_overdue, notify_contract_expiry,
                    alimtalk_enabled, created_at, updated_at
                ) values (?, 'KAKAO', ?, 'ONBOARDED', false, false, false, ?, ?, ?)
                """, userId, "alimtalk-user-" + userId + "@example.com", alimtalkEnabled, now, now);
        jdbcTemplate.update(
                "INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining, contract_reserved, created_at, updated_at) VALUES (?, 30, 30, 0, 5, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                userId);
        jdbcTemplate.update("""
                insert into tenants (
                    user_id, property_id, room_id, name, phone,
                    rent_price, maintenance_fee, deposit_amount, payment_day,
                    billing_timing, rent_billing_cycle, contract_type, parking_enabled,
                    start_date, notify_enabled, due_alimtalk_enabled, created_at, updated_at
                ) values (?, ?, ?, '홍길동', '010-1234-5678', 1000000, 0, 0, 5,
                          'PREPAID', 'MONTHLY', 'ROOM', false, ?, true, ?, ?, ?)
                """, userId, userId, userId, LocalDate.of(2026, 6, 1), dueAlimtalkEnabled, now, now);
    }

    @SpringBootConfiguration
    @org.springframework.boot.context.properties.EnableConfigurationProperties(
            com.landy.core.subscription.infra.revenuecat.RevenueCatProperties.class)
    @EnableAutoConfiguration
    @EntityScan(
            basePackageClasses = {
                Tenant.class,
                User.class,
                Alimtalk.class,
                com.landy.core.subscription.domain.entity.StoreSubscription.class,
                com.landy.core.usage.domain.entity.UsageAllowance.class
            })
    @EnableJpaRepositories(
            basePackageClasses = {
                AlimtalkOutboxEventRepository.class,
                com.landy.core.user.infra.persistence.UserRepository.class,
                com.landy.core.subscription.infra.persistence.StoreSubscriptionRepository.class,
                com.landy.core.usage.infra.persistence.UsageAllowanceRepository.class
            })
    @Import({
        com.landy.core.usage.implementation.UsageAllowanceManager.class,
        com.landy.core.subscription.implementation.SubscriptionAccessReader.class,
        com.landy.core.user.infra.subscription.SubscriptionUserAccountAdapter.class,
        com.landy.core.user.infra.usage.UsageUserAccountAdapter.class,
        com.landy.core.user.implementation.UserReader.class,
        BatchExecutorConfig.class,
        BatchInfrastructureConfig.class,
        DateBasedBatchJobLauncher.class,
        BatchJobOutcomeListener.class,
        JpaConfig.class,
        AlimtalkRecorder.class,
        DueAlimtalkJobConfig.class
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
