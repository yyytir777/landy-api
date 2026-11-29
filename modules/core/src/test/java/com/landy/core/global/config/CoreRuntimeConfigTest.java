package com.landy.core.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.landy.core.global.logging.LogContext;

/** 실행 모듈 설정을 가져오지 않아도 core의 업무 시계와 비동기 실행 배선이 완성되는지 확인한다. */
@DisplayName("core 공용 실행 설정")
class CoreRuntimeConfigTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("예약 작업 설정 없이 서울 시간대의 업무 시계를 제공한다")
    void providesBusinessClockWithoutScheduling() {
        new ApplicationContextRunner().withUserConfiguration(ClockConfig.class).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(Clock.class);
            Clock clock = context.getBean(Clock.class);
            assertThat(clock.getZone()).isEqualTo(ZoneId.of("Asia/Seoul"));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("Boot 실행기에서 별도 스레드로 실행하고 MDC를 전파하며 종료 배선을 등록한다")
    void configuresAsyncExecutionWithoutApp(boolean virtualThreads) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
                .withUserConfiguration(AsyncConfig.class, AsyncShutdownLifecycle.class)
                .withBean(AsyncProbe.class)
                .withPropertyValues(
                        "spring.threads.virtual.enabled=" + virtualThreads,
                        "spring.task.execution.shutdown.await-termination=true",
                        "spring.task.execution.shutdown.await-termination-period=5s")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AsyncShutdownLifecycle.class);
                    AsyncTaskExecutor executor = context.getBean("applicationTaskExecutor", AsyncTaskExecutor.class);
                    Class<? extends AsyncTaskExecutor> executorType =
                            virtualThreads ? SimpleAsyncTaskExecutor.class : ThreadPoolTaskExecutor.class;
                    assertThat(executor).isInstanceOf(executorType);
                    AsyncShutdownLifecycle shutdownLifecycle = context.getBean(AsyncShutdownLifecycle.class);
                    assertThat(shutdownLifecycle.isRunning()).isTrue();

                    Map<String, String> requestContext =
                            Map.of(LogContext.TRACE_ID, "request-async", LogContext.USER_ID, "42");
                    MDC.setContextMap(requestContext);
                    Thread requestThread = Thread.currentThread();
                    AsyncProbe asyncProbe = context.getBean(AsyncProbe.class);

                    CompletableFuture<AsyncSnapshot> pendingSnapshot = asyncProbe.capture();
                    AsyncSnapshot snapshot = pendingSnapshot.get(5, TimeUnit.SECONDS);

                    assertThat(snapshot.thread()).isNotSameAs(requestThread);
                    assertThat(snapshot.thread().isVirtual()).isEqualTo(virtualThreads);
                    assertThat(snapshot.context()).isEqualTo(requestContext);
                    assertThat(MDC.getCopyOfContextMap()).isEqualTo(requestContext);
                });
    }

    static class AsyncProbe {

        @Async
        public CompletableFuture<AsyncSnapshot> capture() {
            AsyncSnapshot snapshot = new AsyncSnapshot(Thread.currentThread(), MDC.getCopyOfContextMap());
            return CompletableFuture.completedFuture(snapshot);
        }
    }

    private record AsyncSnapshot(Thread thread, Map<String, String> context) {}
}
