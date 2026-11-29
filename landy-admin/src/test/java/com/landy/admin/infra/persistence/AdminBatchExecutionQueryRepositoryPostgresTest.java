package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.application.readmodel.AdminBatchExecutionRow;
import com.landy.admin.fixture.AdminPostgresFlywayTestFixture;
import com.landy.admin.fixture.AdminSharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
@DisplayName("관리자 Batch 실행 이력 조회")
class AdminBatchExecutionQueryRepositoryPostgresTest {

    private static final String JOB_NAME = "dailyNotificationJob";

    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static JobRepository jobRepository;
    private static AdminBatchExecutionQueryRepository queryRepository;

    @BeforeAll
    static void migrateSchema() throws Exception {
        Flyway flyway = AdminPostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load();
        flyway.migrate();
        DataSource dataSource =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        queryRepository = new AdminBatchExecutionQueryRepository(dataSource);

        JdbcJobRepositoryFactoryBean factory = new JdbcJobRepositoryFactoryBean();
        factory.setDataSource(dataSource);
        factory.setTransactionManager(new JdbcTransactionManager(dataSource));
        factory.afterPropertiesSet();
        jobRepository = factory.getObject();

        seedExecution(LocalDate.of(2026, 9, 1), BatchStatus.COMPLETED, "COMPLETED");
        seedExecution(LocalDate.of(2026, 9, 2), BatchStatus.COMPLETED, "COMPLETED_WITH_USER_FAILURES");
        seedExecution(LocalDate.of(2026, 9, 3), BatchStatus.FAILED, "FAILED");
    }

    /** 비식별 파라미터라 JobInstance 식별에는 들어가지 않지만, 어느 정의로 돌았는지는 이력으로 읽을 수 있어야 한다. */
    @Test
    void readsJobVersionFromNonIdentifyingParameter() {
        List<AdminBatchExecutionRow> rows = queryRepository.findPage(null, null, null, null, null, 0, 20);

        assertThat(rows)
                .isNotEmpty()
                .allSatisfy(row -> assertThat(row.jobVersion()).isEqualTo("v1"));
    }

    /** 날짜 범위 필터는 targetDate 파라미터가 ISO 문자열로 저장돼 사전순 비교가 날짜 비교와 같다는 전제 위에 있어, 저장 형식이 바뀌면 이 테스트가 깨진다. */
    @Test
    void filtersByTargetDateRangeInclusively() {
        List<AdminBatchExecutionRow> rows =
                queryRepository.findPage(null, null, null, LocalDate.of(2026, 9, 2), LocalDate.of(2026, 9, 3), 0, 20);

        assertThat(rows).extracting(AdminBatchExecutionRow::targetDate).containsExactly("2026-09-03", "2026-09-02");
        assertThat(queryRepository.count(null, null, null, LocalDate.of(2026, 9, 2), LocalDate.of(2026, 9, 3)))
                .isEqualTo(2);
    }

    @Test
    void filtersPartialUserFailuresByExitCode() {
        List<AdminBatchExecutionRow> rows =
                queryRepository.findPage(null, null, "COMPLETED_WITH_USER_FAILURES", null, null, 0, 20);

        // status는 COMPLETED라 상태 필터로는 정상 실행과 구분되지 않는다.
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().targetDate()).isEqualTo("2026-09-02");
        assertThat(rows.getFirst().status()).isEqualTo("COMPLETED");
    }

    @Test
    void combinesJobNameStatusAndDateFilters() {
        List<AdminBatchExecutionRow> rows = queryRepository.findPage(
                JOB_NAME, "FAILED", null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 3), 0, 20);

        assertThat(rows).extracting(AdminBatchExecutionRow::targetDate).containsExactly("2026-09-03");
    }

    @Test
    void returnsEveryExecutionWhenNoFilterIsGiven() {
        assertThat(queryRepository.count(null, null, null, null, null)).isEqualTo(3);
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
