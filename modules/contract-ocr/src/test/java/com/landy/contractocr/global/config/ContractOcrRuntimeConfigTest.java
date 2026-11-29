package com.landy.contractocr.global.config;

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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** core 설정 없이도 contract-ocr의 업무 시계와 비동기 실행 배선이 완성되는지 확인한다. */
@DisplayName("contract-ocr 실행 설정")
class ContractOcrRuntimeConfigTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("서울 시간대의 업무 시계를 제공하되 같은 JVM의 core Clock 타입 주입은 바꾸지 않는다")
    void providesSeoulClockWithoutTakingOverTypeInjection() {
        new ApplicationContextRunner()
                .withUserConfiguration(ContractOcrClockConfig.class)
                // 통합 실행의 core ClockConfig와 같은 이름·기본 후보 빈이다.
                .withBean("clock", Clock.class, Clock::systemUTC)
                .withBean(TypeInjectedClock.class)
                .withBean(QualifiedClock.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    Clock contractOcrClock = context.getBean(ContractOcrClockConfig.CONTRACT_OCR_CLOCK, Clock.class);
                    assertThat(contractOcrClock.getZone()).isEqualTo(ZoneId.of("Asia/Seoul"));
                    assertThat(((AbstractBeanDefinition) context.getBeanFactory()
                                            .getBeanDefinition(ContractOcrClockConfig.CONTRACT_OCR_CLOCK))
                                    .isDefaultCandidate())
                            .isFalse();
                    assertThat(context.getBean(TypeInjectedClock.class).clock()).isSameAs(context.getBean("clock"));
                    assertThat(context.getBean(QualifiedClock.class).clock()).isSameAs(contractOcrClock);
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("Boot 실행기에서 별도 스레드로 실행하고 MDC를 전파하며 종료 배선을 등록한다")
    void configuresAsyncExecutionWithoutCore(boolean virtualThreads) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
                .withUserConfiguration(ContractOcrAsyncConfig.class, ContractOcrAsyncShutdownLifecycle.class)
                .withBean(AsyncProbe.class)
                .withPropertyValues(
                        "spring.threads.virtual.enabled=" + virtualThreads,
                        "spring.task.execution.shutdown.await-termination=true",
                        "spring.task.execution.shutdown.await-termination-period=5s")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ContractOcrAsyncShutdownLifecycle.class);
                    AsyncTaskExecutor executor = context.getBean("applicationTaskExecutor", AsyncTaskExecutor.class);
                    Class<? extends AsyncTaskExecutor> executorType =
                            virtualThreads ? SimpleAsyncTaskExecutor.class : ThreadPoolTaskExecutor.class;
                    assertThat(executor).isInstanceOf(executorType);
                    assertThat(context.getBean(ContractOcrAsyncShutdownLifecycle.class)
                                    .isRunning())
                            .isTrue();

                    Map<String, String> requestContext = Map.of("traceId", "request-async", "userId", "42");
                    MDC.setContextMap(requestContext);
                    Thread requestThread = Thread.currentThread();

                    AsyncSnapshot snapshot =
                            context.getBean(AsyncProbe.class).capture().get(5, TimeUnit.SECONDS);

                    assertThat(snapshot.thread()).isNotSameAs(requestThread);
                    assertThat(snapshot.thread().isVirtual()).isEqualTo(virtualThreads);
                    assertThat(snapshot.context()).isEqualTo(requestContext);
                    assertThat(MDC.getCopyOfContextMap()).isEqualTo(requestContext);
                });
    }

    static class AsyncProbe {

        @Async
        public CompletableFuture<AsyncSnapshot> capture() {
            return CompletableFuture.completedFuture(
                    new AsyncSnapshot(Thread.currentThread(), MDC.getCopyOfContextMap()));
        }
    }

    private record AsyncSnapshot(Thread thread, Map<String, String> context) {}

    record TypeInjectedClock(Clock clock) {}

    record QualifiedClock(
            @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) Clock clock) {}
}
