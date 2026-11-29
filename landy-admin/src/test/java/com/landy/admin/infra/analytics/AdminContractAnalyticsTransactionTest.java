package com.landy.admin.infra.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import com.landy.admin.domain.event.AdminContractAddedEvent;
import com.landy.admin.domain.event.AdminContractDeletedEvent;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.implementation.AdminTenantCountReader;

/** 관리자 계약 등록·삭제의 분석 이벤트는 DB 커밋 뒤 다른 스레드에서만 나가고, 롤백되면 나가지 않는다. */
@SpringJUnitConfig(AdminContractAnalyticsTransactionTest.TestConfig.class)
@TestPropertySource(properties = "posthog.enabled=true")
class AdminContractAnalyticsTransactionTest {

    private static final AdminContractAddedEvent ADDED =
            new AdminContractAddedEvent(10L, 20L, 30L, 40L, AdminRentChargeFrequency.MONTHLY, 500_000L);

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ThreadPoolTaskExecutor taskExecutor;

    @Autowired
    @Qualifier(AdminPostHogConfiguration.ADMIN_POST_HOG) private PostHogInterface postHog;

    @Autowired
    private AdminTenantCountReader tenantCountReader;

    @Autowired
    private TestConfig testConfig;

    @BeforeEach
    void setUp() throws Exception {
        drainAsyncTasks();
        reset(postHog, tenantCountReader);
        testConfig.uncaughtExceptions.clear();
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS committed_tenant (tenant_id BIGINT PRIMARY KEY)");
        jdbcTemplate.update("DELETE FROM committed_tenant");
        when(tenantCountReader.findRegisteredTenantCount(20L))
                .thenAnswer(invocation -> Optional.of((long) committedTenantCount()));
    }

    @Test
    void capturesAfterDatabaseCommitOnAnotherThread() throws Exception {
        Thread callerThread = Thread.currentThread();
        AtomicReference<Thread> captureThread = new AtomicReference<>();
        AtomicInteger rowsVisibleWhenCaptured = new AtomicInteger(-1);
        doAnswer(invocation -> {
                    captureThread.set(Thread.currentThread());
                    rowsVisibleWhenCaptured.set(committedTenantCount());
                    return null;
                })
                .when(postHog)
                .capture(eq("20"), eq("contract_added"), any(PostHogCaptureOptions.class));

        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (?)", ADDED.tenantId());
            eventPublisher.publishEvent(ADDED);
            // 즉시 실행되는 일반 @EventListener로 바뀌어도 검출하도록 현재 큐까지 끝낸다.
            assertThatNoException().isThrownBy(this::drainAsyncTasks);
            verifyNoInteractions(postHog);
            // 이벤트 synchronization보다 뒤에 등록하여 BEFORE_COMMIT으로 바뀌어도 전송을 검출한다.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    assertThatNoException().isThrownBy(AdminContractAnalyticsTransactionTest.this::drainAsyncTasks);
                    verifyNoInteractions(postHog);
                }
            });
        });
        drainAsyncTasks();

        verify(postHog).capture(eq("20"), eq("contract_added"), any(PostHogCaptureOptions.class));
        assertThat(captureThread.get()).isNotNull().isNotSameAs(callerThread);
        assertThat(rowsVisibleWhenCaptured.get()).isEqualTo(1);
        assertSynchronizedCount(1L);
        assertThat(testConfig.uncaughtExceptions).isEmpty();
    }

    @Test
    void deletionRefreshesTheCountOnlyAfterCommit() throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (10)");
            eventPublisher.publishEvent(new AdminContractDeletedEvent(10L, 20L));
            assertThatNoException().isThrownBy(this::drainAsyncTasks);
            verifyNoInteractions(postHog);
        });
        drainAsyncTasks();

        assertSynchronizedCount(1L);
        assertThat(testConfig.uncaughtExceptions).isEmpty();
    }

    @Test
    void rolledBackRegistrationAndDeletionSendNothing() throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (?)", ADDED.tenantId());
            eventPublisher.publishEvent(ADDED);
            eventPublisher.publishEvent(new AdminContractDeletedEvent(10L, 20L));
            status.setRollbackOnly();
        });
        drainAsyncTasks();

        assertThat(committedTenantCount()).isZero();
        verifyNoInteractions(postHog, tenantCountReader);
    }

    @Test
    void countQueryFailureDoesNotPreventContractCaptureOrCommit() throws Exception {
        when(tenantCountReader.findRegisteredTenantCount(20L)).thenThrow(new IllegalStateException("query failed"));
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (10)");
            eventPublisher.publishEvent(ADDED);
        });
        drainAsyncTasks();

        verify(postHog).capture(eq("20"), eq("contract_added"), any(PostHogCaptureOptions.class));
        assertThat(committedTenantCount()).isEqualTo(1);
        assertThat(testConfig.uncaughtExceptions).isEmpty();
    }

    private int committedTenantCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM committed_tenant", Integer.class);
    }

    private void assertSynchronizedCount(long count) {
        ArgumentCaptor<PostHogCaptureOptions> options = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("20"), eq("$set"), options.capture());
        assertThat(options.getValue().getUserProperties()).containsEntry("tenant_count", count);
    }

    private void drainAsyncTasks() throws Exception {
        // 단일 작업 스레드의 barrier이므로 sleep이나 호출 횟수 polling 없이 앞선 작업 완료를 보장한다.
        taskExecutor.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAsync
    @EnableTransactionManagement
    @Import({AdminContractAddedPostHogListener.class, AdminTenantCountPostHogListener.class})
    static class TestConfig implements AsyncConfigurer {

        private final List<Throwable> uncaughtExceptions = new CopyOnWriteArrayList<>();

        @Override
        public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
            return (exception, method, params) -> uncaughtExceptions.add(exception);
        }

        @Bean(name = AdminPostHogConfiguration.ADMIN_POST_HOG, defaultCandidate = false)
        PostHogInterface adminPostHog() {
            return mock(PostHogInterface.class);
        }

        @Bean
        AdminTenantCountReader adminTenantCountReader() {
            return mock(AdminTenantCountReader.class);
        }

        @Bean
        ThreadPoolTaskExecutor taskExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(1);
            executor.setMaxPoolSize(1);
            executor.setThreadNamePrefix("admin-posthog-test-");
            return executor;
        }

        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:admin-contract-posthog;DB_CLOSE_DELAY=-1", "sa", "");
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        JdbcTransactionManager transactionManager(DataSource dataSource) {
            return new JdbcTransactionManager(dataSource);
        }

        @Bean
        TransactionTemplate transactionTemplate(JdbcTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }
    }
}
