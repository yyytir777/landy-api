package com.landy.core.rental.tenant.infra.analytics;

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

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.beans.factory.annotation.Autowired;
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

import com.landy.core.auth.domain.event.UserLoggedInEvent;
import com.landy.core.auth.implementation.JwtTokenCodec;
import com.landy.core.auth.implementation.LoginTokenIssuer;
import com.landy.core.auth.implementation.RefreshTokenStore;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.event.ContractDeletedEvent;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.implementation.TenantCountReader;
import com.landy.core.user.domain.event.UserProfileLoadedEvent;

@SpringJUnitConfig(ContractAddedPostHogTransactionTest.TestConfig.class)
@TestPropertySource(properties = "posthog.enabled=true")
class ContractAddedPostHogTransactionTest {

    private static final ContractAddedEvent EVENT =
            new ContractAddedEvent(10L, 20L, 30L, 40L, BillingCycle.MONTHLY, 500_000L);

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ThreadPoolTaskExecutor taskExecutor;

    @Autowired
    private PostHogInterface postHog;

    @Autowired
    private TenantCountReader tenantCountReader;

    @Autowired
    private LoginTokenIssuer loginTokenIssuer;

    @Autowired
    private RefreshTokenStore refreshTokenStore;

    @Autowired
    private JwtUtils jwtUtils;

    @Autowired
    private TestConfig testConfig;

    @BeforeEach
    void setUp() throws Exception {
        drainAsyncTasks();
        reset(postHog, tenantCountReader, refreshTokenStore, jwtUtils);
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
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (?)", EVENT.tenantId());
            eventPublisher.publishEvent(EVENT);
            // 즉시 실행되는 일반 @EventListener로 바뀌어도 검출하도록 현재 큐까지 끝낸다.
            assertThatNoException().isThrownBy(this::drainAsyncTasks);
            verifyNoInteractions(postHog);
            // 이벤트 synchronization보다 뒤에 등록하여 BEFORE_COMMIT으로 바뀌어도 전송을 검출한다.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    assertThatNoException().isThrownBy(ContractAddedPostHogTransactionTest.this::drainAsyncTasks);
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
    void doesNotCaptureRolledBackRegistration() throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (?)", EVENT.tenantId());
            eventPublisher.publishEvent(EVENT);
            status.setRollbackOnly();
        });
        drainAsyncTasks();

        assertThat(committedTenantCount()).isZero();
        verifyNoInteractions(postHog);
    }

    private int committedTenantCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM committed_tenant", Integer.class);
    }

    static Stream<Object> profileRefreshEvents() {
        return Stream.of(
                new UserLoggedInEvent(20L), new UserProfileLoadedEvent(20L), new ContractDeletedEvent(10L, 20L));
    }

    @ParameterizedTest
    @MethodSource("profileRefreshEvents")
    void refreshesPersonOnlyAfterCommit(Object event) throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (10)");
            eventPublisher.publishEvent(event);
            assertThatNoException().isThrownBy(this::drainAsyncTasks);
            verifyNoInteractions(postHog);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    assertThatNoException().isThrownBy(ContractAddedPostHogTransactionTest.this::drainAsyncTasks);
                    verifyNoInteractions(postHog);
                }
            });
        });
        drainAsyncTasks();

        assertSynchronizedCount(1L);
        assertThat(testConfig.uncaughtExceptions).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("profileRefreshEvents")
    void rolledBackTriggersDoNotQueryOrSendPersonProperties(Object event) throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            eventPublisher.publishEvent(event);
            status.setRollbackOnly();
        });
        drainAsyncTasks();

        verifyNoInteractions(postHog, tenantCountReader);
    }

    @Test
    void loginStartsATransactionWhenTheCallerHasNone() throws Exception {
        when(jwtUtils.getAccessToken(any())).thenReturn("access");
        when(jwtUtils.getRefreshToken(any())).thenReturn("refresh");
        when(jwtUtils.getExpiration("refresh")).thenReturn(new Date(System.currentTimeMillis() + 60_000));
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isTrue();
                    verifyNoInteractions(postHog);
                    return null;
                })
                .when(refreshTokenStore)
                .save(eq("refresh"), eq(20L), any(Date.class));

        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        loginTokenIssuer.issue(20L);
        drainAsyncTasks();

        assertSynchronizedCount(0L);
    }

    /** 개수 동기화를 등록 이벤트와 별도 리스너로 격리한 계약을 실제 비동기 커밋 경로로 고정한다. */
    @Test
    void countQueryFailureDoesNotPreventContractCaptureOrCommit() throws Exception {
        when(tenantCountReader.findRegisteredTenantCount(20L)).thenThrow(new IllegalStateException("query failed"));
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO committed_tenant (tenant_id) VALUES (10)");
            eventPublisher.publishEvent(EVENT);
        });
        drainAsyncTasks();

        verify(postHog).capture(eq("20"), eq("contract_added"), any(PostHogCaptureOptions.class));
        assertThat(committedTenantCount()).isEqualTo(1);
        assertThat(testConfig.uncaughtExceptions).isEmpty();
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
    @Import({
        ContractAddedPostHogListener.class,
        TenantCountPostHogListener.class,
        LoginTokenIssuer.class,
        JwtTokenCodec.class
    })
    static class TestConfig implements AsyncConfigurer {

        private final List<Throwable> uncaughtExceptions = new CopyOnWriteArrayList<>();

        @Override
        public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
            return (exception, method, params) -> uncaughtExceptions.add(exception);
        }

        @Bean
        PostHogInterface postHog() {
            return mock(PostHogInterface.class);
        }

        @Bean
        TenantCountReader tenantCountReader() {
            return mock(TenantCountReader.class);
        }

        @Bean
        RefreshTokenStore refreshTokenStore() {
            return mock(RefreshTokenStore.class);
        }

        @Bean
        JwtUtils jwtUtils() {
            return mock(JwtUtils.class);
        }

        @Bean
        ThreadPoolTaskExecutor taskExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(1);
            executor.setMaxPoolSize(1);
            executor.setThreadNamePrefix("posthog-test-");
            return executor;
        }

        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:tenant-added-posthog;DB_CLOSE_DELAY=-1", "sa", "");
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
