package com.landy.batch.subscription.infra.batch.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;

/**
 * 운영과 같은 JDBC JobRepository로 지운다. mock 저장소는 version 없는 instance 삭제가 낙관적 잠금에 걸려 항상 되돌려지는
 * 실패를 보여 주지 못한다.
 */
class SubscriptionReconciliationHistoryCleanerTest {

    private static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");
    private static final String JOB = "subscriptionReconciliationJob";

    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;
    private JobRepository repository;

    @BeforeEach
    void setUp() throws Exception {
        source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        new ResourceDatabasePopulator(new ClassPathResource("org/springframework/batch/core/schema-h2.sql"))
                .execute(source);
        JdbcJobRepositoryFactoryBean factory = new JdbcJobRepositoryFactoryBean();
        factory.setDataSource(source);
        factory.setTransactionManager(new JdbcTransactionManager(source));
        factory.afterPropertiesSet();
        repository = factory.getObject();
    }

    @AfterEach
    void tearDown() {
        jdbc.execute("shutdown");
    }

    @Test
    void deletesOnlyOldTerminalReconciliationHistoryWithoutTouchingActiveOrDailyJobs() {
        LocalDateTime recent = LocalDateTime.ofInstant(NOW, ZoneId.systemDefault());
        LocalDateTime old = recent.minusDays(31);
        long oldCompleted = seed(JOB, 1, BatchStatus.COMPLETED, old);
        long recentCompleted = seed(JOB, 2, BatchStatus.COMPLETED, recent);
        long oldStarted = seed(JOB, 3, BatchStatus.STARTED, old);
        long oldFailed = seed(JOB, 4, BatchStatus.FAILED, old);
        long dailyJob = seed("dailyNotificationJob", 5, BatchStatus.COMPLETED, old);
        long oldUnknown = seed(JOB, 6, BatchStatus.UNKNOWN, old);

        new SubscriptionReconciliationHistoryCleaner(source, repository).clean(NOW);

        assertThat(instanceIds()).containsExactly(recentCompleted, oldStarted, dailyJob, oldUnknown);
        assertThat(executionCount(oldCompleted)).isZero();
        assertThat(executionCount(oldFailed)).isZero();
        assertThat(executionCount(recentCompleted)).isOne();
        assertThat(executionCount(dailyJob)).isOne();
    }

    private long seed(String jobName, long window, BatchStatus status, LocalDateTime timestamp) {
        JobParameters parameters = new JobParametersBuilder()
                .addLong("windowStartEpochSecond", window)
                .toJobParameters();
        JobInstance instance = repository.createJobInstance(jobName, parameters);
        JobExecution execution = repository.createJobExecution(instance, parameters, new ExecutionContext());
        jdbc.update(
                "update batch_job_execution set status = ?, create_time = ?, last_updated = ? where job_execution_id = ?",
                status.name(),
                timestamp,
                timestamp,
                execution.getId());
        return instance.getId();
    }

    private List<Long> instanceIds() {
        return jdbc.queryForList("select job_instance_id from batch_job_instance order by job_instance_id", Long.class);
    }

    private int executionCount(long instanceId) {
        return jdbc.queryForObject(
                "select count(*) from batch_job_execution where job_instance_id = ?", Integer.class, instanceId);
    }
}
