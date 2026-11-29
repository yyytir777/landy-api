package com.landy.batch.maintenance.infra.batch;

import static com.landy.batch.maintenance.infra.batch.photocleanup.MaintenancePhotoCleanupJobConfig.MAINTENANCE_PHOTO_CLEANUP_JOB_NAME;
import static com.landy.batch.maintenance.infra.batch.requestexpiry.MaintenanceRequestExpiryJobConfig.MAINTENANCE_REQUEST_EXPIRY_JOB_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.configuration.support.MapJobRegistry;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.support.TaskExecutorJobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.batch.core.scope.StepScope;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.PostgresBatchLaunchLock;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.maintenance.implementation.MaintenanceExpiryProcessor;
import com.landy.batch.maintenance.implementation.MaintenancePhotoCleaner;
import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;
import com.landy.batch.maintenance.infra.batch.photocleanup.MaintenancePhotoCleanupJobConfig;
import com.landy.batch.maintenance.infra.batch.requestexpiry.MaintenanceRequestExpiryJobConfig;
import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** 실제 Job·Step과 PostgreSQL 실행 이력으로 집수리 묶음 처리의 실패·재시작·중복 실행 경계를 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class MaintenanceJobsPostgresTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 17);
    private static final Instant FIRST_START = Instant.parse("2026-09-30T01:00:00Z");
    private static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private final AtomicReference<Instant> currentInstant = new AtomicReference<>(FIRST_START);
    private final List<SweepCall> sweepCalls = new ArrayList<>();
    private final Deque<MaintenanceSweepResult> sweepResults = new ArrayDeque<>();
    private DataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private JobRepository jobRepository;
    private TransactionTemplate independentTransaction;
    private AnnotationConfigApplicationContext context;
    private TaskExecutorJobOperator jobOperator;
    private DateBasedBatchJobLauncher dateBasedBatchJobLauncher;
    private MaintenanceExpiryProcessor maintenanceExpiryProcessor;
    private MaintenancePhotoCleaner maintenancePhotoCleaner;

    @BeforeAll
    static void migrateSchemaOnce() {
        Flyway flyway = PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load();
        flyway.migrate();
        JdbcTemplate schema = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        // 업무 엔티티 대신 독립 DB 커밋을 표시한다. 실제 항목별 변경 정책은 core의 PostgreSQL 테스트가 검증한다.
        schema.execute("create table maintenance_batch_commit_probe (page_number integer primary key)");
    }

    @BeforeEach
    void createProductionJobsWithPostgresMetadata() throws Exception {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbcTemplate = new JdbcTemplate(dataSource);
        // V45의 metadata FK를 모두 포함한다. 업무 스키마는 그대로 두고 각 시나리오의 실행 이력만 격리한다.
        jdbcTemplate.execute("""
                TRUNCATE TABLE batch_step_execution_context, batch_job_execution_context,
                    batch_job_execution_params, batch_step_execution, batch_job_execution,
                    batch_job_instance, maintenance_batch_commit_probe RESTART IDENTITY
                """);
        // Batch ID sequence는 identity 컬럼 소유가 아니므로 TRUNCATE RESTART IDENTITY와 별도로 초기화한다.
        jdbcTemplate.execute("ALTER SEQUENCE batch_job_instance_seq RESTART WITH 1");
        jdbcTemplate.execute("ALTER SEQUENCE batch_job_execution_seq RESTART WITH 1");
        jdbcTemplate.execute("ALTER SEQUENCE batch_step_execution_seq RESTART WITH 1");
        JdbcTransactionManager transactionManager = new JdbcTransactionManager(dataSource);
        independentTransaction = new TransactionTemplate(transactionManager);
        independentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        JdbcJobRepositoryFactoryBean repositoryFactory = new JdbcJobRepositoryFactoryBean();
        repositoryFactory.setDataSource(dataSource);
        repositoryFactory.setTransactionManager(transactionManager);
        repositoryFactory.afterPropertiesSet();
        jobRepository = Objects.requireNonNull(repositoryFactory.getObject());

        currentInstant.set(FIRST_START);
        sweepCalls.clear();
        sweepResults.clear();
        Clock clock = mock(Clock.class);
        given(clock.getZone()).willReturn(SERVICE_ZONE);
        given(clock.instant()).willAnswer(invocation -> currentInstant.get());
        maintenanceExpiryProcessor = mock(MaintenanceExpiryProcessor.class);
        maintenancePhotoCleaner = mock(MaintenancePhotoCleaner.class);

        context = new AnnotationConfigApplicationContext();
        context.getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "maintenance-test",
                        Map.of(
                                "maintenance.expiry.page-size", "2",
                                "maintenance.expiry.max-pages-per-run", "2",
                                "maintenance.photo-cleanup.page-size", "3",
                                "maintenance.photo-cleanup.max-pages-per-run", "3")));
        context.registerBean("stepScope", StepScope.class);
        context.registerBean(DataSource.class, () -> dataSource);
        context.registerBean(JobRepository.class, () -> jobRepository);
        context.registerBean(Clock.class, () -> clock);
        context.registerBean(MaintenanceExpiryProcessor.class, () -> maintenanceExpiryProcessor);
        context.registerBean(MaintenancePhotoCleaner.class, () -> maintenancePhotoCleaner);
        context.registerBean(BatchJobOutcomeListener.class, () -> mock(BatchJobOutcomeListener.class));
        context.register(MaintenanceRequestExpiryJobConfig.class, MaintenancePhotoCleanupJobConfig.class);
        context.refresh();

        Job expiryJob = context.getBean(MAINTENANCE_REQUEST_EXPIRY_JOB_NAME, Job.class);
        Job photoJob = context.getBean(MAINTENANCE_PHOTO_CLEANUP_JOB_NAME, Job.class);
        MapJobRegistry jobRegistry = new MapJobRegistry();
        jobRegistry.register(expiryJob);
        jobRegistry.register(photoJob);
        jobOperator = new TaskExecutorJobOperator();
        jobOperator.setJobRepository(jobRepository);
        jobOperator.setJobRegistry(jobRegistry);
        jobOperator.setTaskExecutor(new SyncTaskExecutor());
        jobOperator.afterPropertiesSet();
        dateBasedBatchJobLauncher = new DateBasedBatchJobLauncher(
                jobOperator, jobRepository, new PostgresBatchLaunchLock(dataSource), List.of(expiryJob, photoJob));
    }

    @AfterEach
    void closeJobContext() {
        if (context != null) {
            context.close();
        }
    }

    @ParameterizedTest
    @EnumSource(MaintenanceJobKind.class)
    void itemFailureAfterMultiplePagesRestartsSameInstanceWithFreshCursorAndTime(MaintenanceJobKind jobKind)
            throws Exception {
        stubSweep(jobKind);
        sweepResults.add(MaintenanceSweepResult.of(20L, jobKind.pageSize, jobKind.pageSize - 1, 1, true));
        sweepResults.add(MaintenanceSweepResult.of(40L, jobKind.pageSize, jobKind.pageSize, 0, false));
        Job job = context.getBean(jobKind.jobName, Job.class);

        JobExecution failedExecution = jobOperator.start(job, parameters());

        assertPersistedStatus(failedExecution, BatchStatus.FAILED);
        verify(context.getBean(BatchJobOutcomeListener.class)).afterJob(failedExecution);
        assertThat(failedExecution.getAllFailureExceptions())
                .anySatisfy(failure -> assertThat(failure)
                        .hasMessageStartingWith(jobKind.label + " 미완료")
                        .hasMessageContaining("failed=1"));
        LocalDateTime firstSweepTime = LocalDateTime.ofInstant(FIRST_START, SERVICE_ZONE);
        assertThat(sweepCalls)
                .containsExactly(
                        new SweepCall(firstSweepTime, 0L, jobKind.pageSize),
                        new SweepCall(firstSweepTime, 20L, jobKind.pageSize));
        assertThat(committedPageCount()).isEqualTo(2);

        Instant restartTime = FIRST_START.plusSeconds(3_600);
        currentInstant.set(restartTime);
        sweepResults.add(MaintenanceSweepResult.of(10L, 1, 1, 0, false));

        JobExecution restartedExecution = jobOperator.restart(failedExecution);

        assertPersistedStatus(restartedExecution, BatchStatus.COMPLETED);
        verify(context.getBean(BatchJobOutcomeListener.class)).afterJob(restartedExecution);
        assertThat(restartedExecution.getJobInstance().getInstanceId())
                .isEqualTo(failedExecution.getJobInstance().getInstanceId());
        assertThat(restartedExecution.getId()).isNotEqualTo(failedExecution.getId());
        assertThat(sweepCalls).hasSize(3);
        assertThat(sweepCalls.get(2))
                .isEqualTo(new SweepCall(LocalDateTime.ofInstant(restartTime, SERVICE_ZONE), 0L, jobKind.pageSize));
        assertThat(committedPageCount()).isEqualTo(3);
        assertThat(jobRepository.getJobExecutions(restartedExecution.getJobInstance()))
                .hasSize(2);
    }

    @ParameterizedTest
    @EnumSource(MaintenanceJobKind.class)
    void pageLimitFailureCanRecoverAndCompletedDateCannotExecuteAgain(MaintenanceJobKind jobKind) throws Exception {
        stubSweep(jobKind);
        for (int page = 1; page <= jobKind.maxPages; page++) {
            sweepResults.add(MaintenanceSweepResult.of(page * 20L, jobKind.pageSize, jobKind.pageSize, 0, true));
        }
        Job job = context.getBean(jobKind.jobName, Job.class);
        JobParameters jobParameters = parameters();

        JobExecution failedExecution = jobOperator.start(job, jobParameters);

        assertPersistedStatus(failedExecution, BatchStatus.FAILED);
        assertThat(failedExecution.getAllFailureExceptions())
                .anySatisfy(failure -> assertThat(failure)
                        .hasMessageStartingWith(jobKind.label + " 미완료")
                        .hasMessageContaining("remaining=true", "processedPages=" + jobKind.maxPages));
        assertThat(sweepCalls).hasSize(jobKind.maxPages);
        assertThat(committedPageCount()).isEqualTo(jobKind.maxPages);

        sweepResults.add(MaintenanceSweepResult.of(50L, 1, 1, 0, false));
        JobExecution completedExecution = jobOperator.start(job, jobParameters);

        assertPersistedStatus(completedExecution, BatchStatus.COMPLETED);
        assertThat(completedExecution.getJobInstance().getInstanceId())
                .isEqualTo(failedExecution.getJobInstance().getInstanceId());
        assertThatThrownBy(() -> jobOperator.start(job, jobParameters))
                .isInstanceOf(JobInstanceAlreadyCompleteException.class);
        assertThatNoException().isThrownBy(() -> dateBasedBatchJobLauncher.launch(jobKind.jobName, TARGET_DATE));
        assertThat(jobRepository.getJobExecutions(completedExecution.getJobInstance()))
                .hasSize(2);
        assertThat(sweepCalls).hasSize(jobKind.maxPages + 1);
        assertThat(committedPageCount()).isEqualTo(jobKind.maxPages + 1);
    }

    private void stubSweep(MaintenanceJobKind jobKind) {
        if (jobKind == MaintenanceJobKind.REQUEST_EXPIRY) {
            given(maintenanceExpiryProcessor.expireBatch(any(LocalDateTime.class), anyLong(), eq(jobKind.pageSize)))
                    .willAnswer(invocation -> recordIndependentPage(
                            invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
        } else {
            given(maintenancePhotoCleaner.cleanupBatch(any(LocalDateTime.class), anyLong(), eq(jobKind.pageSize)))
                    .willAnswer(invocation -> recordIndependentPage(
                            invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
        }
    }

    /** Step의 바깥 DB 트랜잭션 없이 업무 묶음이 독립 커밋하고, 이후 Step 실패에도 결과가 남는지 확인한다. */
    private MaintenanceSweepResult recordIndependentPage(LocalDateTime sweepTime, long afterId, int limit) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(TransactionSynchronizationManager.hasResource(dataSource)).isFalse();
        sweepCalls.add(new SweepCall(sweepTime, afterId, limit));
        int pageNumber = sweepCalls.size();
        independentTransaction.executeWithoutResult(transaction ->
                jdbcTemplate.update("insert into maintenance_batch_commit_probe(page_number) values (?)", pageNumber));
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        currentInstant.updateAndGet(instant -> instant.plusSeconds(30));
        return sweepResults.removeFirst();
    }

    private void assertPersistedStatus(JobExecution execution, BatchStatus expectedStatus) {
        JobExecution persistedExecution = jobRepository.getJobExecution(execution.getId());
        assertThat(persistedExecution).isNotNull();
        assertThat(persistedExecution.getStatus()).isEqualTo(expectedStatus);
        assertThat(persistedExecution.getStepExecutions()).hasSize(1);
        StepExecution persistedStep =
                persistedExecution.getStepExecutions().iterator().next();
        assertThat(persistedStep.getStatus()).isEqualTo(expectedStatus);
    }

    private int committedPageCount() {
        return Objects.requireNonNull(
                jdbcTemplate.queryForObject("select count(*) from maintenance_batch_commit_probe", Integer.class));
    }

    private JobParameters parameters() {
        return new JobParametersBuilder()
                .addLocalDate(DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER, TARGET_DATE)
                .addString(DateBasedBatchJobLauncher.JOB_VERSION_PARAMETER, "v1", false)
                .toJobParameters();
    }

    private record SweepCall(LocalDateTime sweepTime, long afterId, int limit) {}

    private enum MaintenanceJobKind {
        REQUEST_EXPIRY(MAINTENANCE_REQUEST_EXPIRY_JOB_NAME, "집수리 요청 만료", 2, 2),
        PHOTO_CLEANUP(MAINTENANCE_PHOTO_CLEANUP_JOB_NAME, "집수리 사진 정리", 3, 3);

        private final String jobName;
        private final String label;
        private final int pageSize;
        private final int maxPages;

        MaintenanceJobKind(String jobName, String label, int pageSize, int maxPages) {
            this.jobName = jobName;
            this.label = label;
            this.pageSize = pageSize;
            this.maxPages = maxPages;
        }
    }
}
