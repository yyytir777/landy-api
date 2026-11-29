package com.landy.batch.global.infra.batch.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Batch 실행 상태 조회")
class BatchExecutionStatusRepositoryPostgresTest {

    private static final String JOB_NAME = "dailyNotificationJob";

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;

    private final List<JobInstance> perTestInstances = new ArrayList<>();
    private static JobRepository jobRepository;
    private static BatchExecutionStatusRepository statusRepository;

    @BeforeAll
    static void migrateSchema() throws Exception {
        Flyway flyway = PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load();
        flyway.migrate();
        DataSource dataSource =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbcClient = JdbcClient.create(dataSource);
        statusRepository = new BatchExecutionStatusRepository(dataSource);

        JdbcJobRepositoryFactoryBean factory = new JdbcJobRepositoryFactoryBean();
        factory.setDataSource(dataSource);
        factory.setTransactionManager(new JdbcTransactionManager(dataSource));
        factory.afterPropertiesSet();
        jobRepository = factory.getObject();

        seedExecution(LocalDate.of(2026, 9, 1), BatchStatus.COMPLETED, "COMPLETED");
        seedExecution(LocalDate.of(2026, 9, 2), BatchStatus.COMPLETED, "COMPLETED_WITH_USER_FAILURES");
        seedExecution(LocalDate.of(2026, 9, 3), BatchStatus.FAILED, "FAILED");
    }

    /** 개별 테스트가 만든 실행은 공유 seed를 오염시키지 않도록 되돌린다. */
    @AfterEach
    void removeExecutionsSeededByTest() {
        perTestInstances.forEach(jobRepository::deleteJobInstance);
        perTestInstances.clear();
    }

    /** 실제 Flyway가 남긴 행을 확인해 관리자에서 예약을 조회·수정할 수 있는지 보장한다. */
    @Test
    void migratedSchedulesMatchDeclaredKeysAndDefaultCron() {
        Map<String, String> expected = Arrays.stream(BatchScheduleKey.values())
                .collect(Collectors.toMap(Enum::name, BatchScheduleKey::getDefaultCronExpression));
        Map<String, String> migrated = jdbcClient
                .sql("select schedule_key, cron_expression from batch_schedules")
                .query((row, rowNumber) -> Map.entry(row.getString("schedule_key"), row.getString("cron_expression")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        assertThat(migrated).containsExactlyInAnyOrderEntriesOf(expected);
    }

    /** 배포 게이트가 보는 값이다. 인스턴스가 여럿이어도 메타데이터는 하나라 클러스터 전체의 답이 된다. */
    @Test
    void reportsNoActiveExecutionWhenEveryExecutionHasEnded() {
        assertThat(statusRepository.hasActiveExecutionSince(LocalDateTime.now().minusMinutes(10)))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = BatchStatus.class,
            names = {"STARTING", "STARTED", "STOPPING"})
    void reportsActiveExecutionWhileOneIsStillRunning(BatchStatus status) {
        perTestInstances.add(seedExecution(LocalDate.of(2026, 9, 4), status, "EXECUTING"));

        assertThat(statusRepository.hasActiveExecutionSince(LocalDateTime.now().minusMinutes(10)))
                .isTrue();
    }

    /** 강제 종료로 STARTED에 박힌 행까지 실행 중으로 보면 사람이 손대기 전까지 모든 배포가 막힌다. */
    @ParameterizedTest
    @EnumSource(
            value = BatchStatus.class,
            names = {"STARTING", "STARTED", "STOPPING"})
    void ignoresRunningExecutionsThatStoppedBeingUpdated(BatchStatus status) {
        JobInstance instance = seedExecution(LocalDate.of(2026, 9, 5), status, "EXECUTING");
        perTestInstances.add(instance);
        jdbcClient
                .sql("update batch_job_execution set create_time = :stale, last_updated = :stale"
                        + " where job_instance_id = :instanceId")
                .param("stale", LocalDateTime.now().minusHours(3))
                .param("instanceId", instance.getId())
                .update();

        assertThat(statusRepository.hasActiveExecutionSince(LocalDateTime.now().minusMinutes(10)))
                .isFalse();
    }

    private static JobInstance seedExecution(LocalDate targetDate, BatchStatus status, String exitCode) {
        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate("targetDate", targetDate)
                .addString("jobVersion", "v1", false)
                .toJobParameters();
        JobInstance instance = jobRepository.createJobInstance(JOB_NAME, parameters);
        JobExecution execution = jobRepository.createJobExecution(instance, parameters, new ExecutionContext());
        execution.setStatus(status);
        execution.setExitStatus(new ExitStatus(exitCode));
        if (!status.isRunning()) {
            execution.setEndTime(LocalDateTime.now());
        }
        jobRepository.update(execution);
        return instance;
    }
}
