package com.landy.batch.global.config;

import java.util.Objects;

import javax.sql.DataSource;

import org.springframework.batch.core.configuration.BatchConfigurationException;
import org.springframework.batch.core.configuration.support.DefaultBatchConfiguration;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import io.micrometer.observation.ObservationRegistry;

/** PostgreSQL의 {@code BATCH_*} 메타데이터로 Job/Step 실행 이력과 재시작 상태를 보존한다. */
@Configuration(proxyBeanMethods = false)
public class BatchInfrastructureConfig extends DefaultBatchConfiguration {

    private final DataSource dataSource;
    private final PlatformTransactionManager batchTransactionManager;
    private final TaskExecutor batchTaskExecutor;
    private final ObservationRegistry observationRegistry;

    public BatchInfrastructureConfig(
            DataSource dataSource,
            @Qualifier(BatchExecutorConfig.BATCH_TASK_EXECUTOR) TaskExecutor batchTaskExecutor,
            ObservationRegistry observationRegistry) {
        this.dataSource = dataSource;
        // 별도 bean으로 노출하면 Boot의 기본 JpaTransactionManager 생성이 back-off해 JPA repository가 깨진다.
        this.batchTransactionManager = new JdbcTransactionManager(dataSource);
        this.batchTaskExecutor = batchTaskExecutor;
        this.observationRegistry = observationRegistry;
    }

    @Override
    @Bean
    public JobRepository jobRepository() {
        JdbcJobRepositoryFactoryBean factory = new JdbcJobRepositoryFactoryBean();
        factory.setDataSource(dataSource);
        factory.setTransactionManager(batchTransactionManager);
        try {
            factory.afterPropertiesSet();
            return Objects.requireNonNull(factory.getObject());
        } catch (Exception exception) {
            throw new BatchConfigurationException("JDBC JobRepository를 구성할 수 없습니다.", exception);
        }
    }

    @Override
    protected PlatformTransactionManager getTransactionManager() {
        return batchTransactionManager;
    }

    @Override
    protected TaskExecutor getTaskExecutor() {
        return batchTaskExecutor;
    }

    @Override
    protected ObservationRegistry getObservationRegistry() {
        return observationRegistry;
    }
}
