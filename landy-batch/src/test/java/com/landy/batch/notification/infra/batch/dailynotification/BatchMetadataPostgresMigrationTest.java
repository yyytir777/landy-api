package com.landy.batch.notification.infra.batch.dailynotification;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_GENERATION_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_JOB_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.TARGET_DATE_PARAMETER;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class BatchMetadataPostgresMigrationTest {

    private static final List<String> EXPECTED_TABLES = List.of(
            "batch_job_instance",
            "batch_job_execution",
            "batch_job_execution_params",
            "batch_step_execution",
            "batch_step_execution_context",
            "batch_job_execution_context");

    private static final List<String> EXPECTED_SEQUENCES =
            List.of("batch_job_instance_seq", "batch_job_execution_seq", "batch_step_execution_seq");

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;
    private static JobRepository jobRepository;
    private static DataSource dataSource;
    private static Flyway flyway;

    @BeforeAll
    static void migrateSchema() throws Exception {
        flyway = PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .outOfOrder(true)
                .load();
        flyway.migrate();
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbcClient = JdbcClient.create(dataSource);

        JdbcJobRepositoryFactoryBean factory = new JdbcJobRepositoryFactoryBean();
        factory.setDataSource(dataSource);
        factory.setTransactionManager(new JdbcTransactionManager(dataSource));
        factory.afterPropertiesSet();
        jobRepository = factory.getObject();
    }

    @Test
    void indexesSoftDeletedScheduledNotificationGenerationHistory() {
        Integer migrationCount = jdbcClient.sql("""
                    select count(*)
                    from flyway_schema_history
                    where version = '46' and success
                    """).query(Integer.class).single();
        String indexDefinition = jdbcClient.sql("""
                    select indexdef
                    from pg_indexes
                    where schemaname = current_schema()
                      and indexname = 'ix_notifications_scheduled_generation_history'
                    """).query(String.class).single();
        IndexState indexState = scheduledNotificationIndexState();

        assertThat(migrationCount).isEqualTo(1);
        assertThat(indexDefinition).contains("tenant_id", "type", "target_date").doesNotContain("WHERE", "deleted_at");
        assertThat(indexState).isEqualTo(new IndexState(true, true));
    }

    @Test
    void jdbcJobRepositoryPersistsExecutionParametersAndRestartCursorOnMigratedSchema() {
        LocalDate targetDate = LocalDate.of(2026, 8, 31);
        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate(TARGET_DATE_PARAMETER, targetDate)
                .toJobParameters();
        JobInstance instance = jobRepository.createJobInstance(DAILY_NOTIFICATION_JOB_NAME, parameters);
        JobExecution execution = jobRepository.createJobExecution(instance, parameters, new ExecutionContext());
        execution.setStatus(BatchStatus.STARTED);
        execution.setStartTime(LocalDateTime.now());
        jobRepository.update(execution);

        StepExecution step = jobRepository.createStepExecution(DAILY_NOTIFICATION_GENERATION_STEP_NAME, execution);
        step.setStatus(BatchStatus.STARTED);
        step.setStartTime(LocalDateTime.now());
        step.getExecutionContext().putLong("test.restart.position", 42L);
        jobRepository.update(step);
        jobRepository.updateExecutionContext(step);

        JobExecution persisted = jobRepository.getLastJobExecution(DAILY_NOTIFICATION_JOB_NAME, parameters);

        assertThat(persisted).isNotNull();
        assertThat(persisted.getJobParameters().getLocalDate(TARGET_DATE_PARAMETER))
                .isEqualTo(targetDate);
        StepExecution persistedStep = jobRepository.getStepExecution(step.getId());
        assertThat(persistedStep).isNotNull();
        assertThat(persistedStep.getStatus()).isEqualTo(BatchStatus.STARTED);
        assertThat(persistedStep.getExecutionContext().getLong("test.restart.position"))
                .isEqualTo(42L);
    }

    private static IndexState scheduledNotificationIndexState() {
        return jdbcClient
                .sql("""
                    select i.indisvalid, i.indisready
                    from pg_index i
                    join pg_class c on c.oid = i.indexrelid
                    join pg_namespace n on n.oid = c.relnamespace
                    where n.nspname = current_schema()
                      and c.relname = 'ix_notifications_scheduled_generation_history'
                    """)
                .query((resultSet, rowNum) ->
                        new IndexState(resultSet.getBoolean("indisvalid"), resultSet.getBoolean("indisready")))
                .single();
    }

    private record IndexState(boolean valid, boolean ready) {}
}
