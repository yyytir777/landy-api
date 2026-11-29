package com.landy.contractocr.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.task.ThreadPoolTaskExecutorBuilder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * contract-ocr 비동기 리스너도 DB 자원을 닫기 전에 처리를 마치고, 컨텍스트 재사용과 지연 작업의 취소 상태를 보존한다.
 * core {@code AsyncShutdownLifecycle}과 같은 의미를 같은 시나리오로 확인한다.
 */
@DisplayName("contract-ocr 비동기 실행기 종료 수명 주기")
class ContractOcrAsyncShutdownLifecycleTest {

    @ParameterizedTest
    @MethodSource("restartableContextExecutors")
    @DisplayName("컨텍스트를 일시 정지한 뒤 재사용해도 비동기 작업을 실행한다")
    void acceptsTasksAfterContextRestart(AsyncTaskExecutor executor) throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean("applicationTaskExecutor", AsyncTaskExecutor.class, () -> executor);
            context.registerBean(ContractOcrAsyncShutdownLifecycle.class);
            context.refresh();
            assertThat(executor.submit(() -> "before pause").get(2, TimeUnit.SECONDS))
                    .isEqualTo("before pause");

            // Spring 7의 테스트 캐시는 다른 컨텍스트로 전환할 때 pause하고, 재사용 시 restart한다.
            context.pause();
            context.restart();

            assertThat(executor.submit(() -> "after restart").get(2, TimeUnit.SECONDS))
                    .isEqualTo("after restart");
        }
    }

    private static Stream<AsyncTaskExecutor> restartableContextExecutors() {
        ThreadPoolTaskExecutor threadPool = new ThreadPoolTaskExecutorBuilder()
                .awaitTermination(true)
                .awaitTerminationPeriod(Duration.ofSeconds(5))
                .build();
        SimpleAsyncTaskExecutor simple = new SimpleAsyncTaskExecutor();
        simple.setTaskTerminationTimeout(5_000);
        return Stream.of(threadPool, simple);
    }

    @Test
    @DisplayName("컨텍스트 종료 시 DB 자원을 닫기 전에 진행 중인 비동기 작업의 결과 기록을 마친다")
    void drainsTasksBeforeOtherBeansAreDestroyed() throws Exception {
        CountDownLatch shutdownStarted = new CountDownLatch(1);
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch finishTask = new CountDownLatch(1);
        AtomicBoolean resourceClosed = new AtomicBoolean();
        AtomicBoolean wroteResultWithOpenResource = new AtomicBoolean();
        AtomicBoolean queuedTaskWroteResultWithOpenResource = new AtomicBoolean();
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            // 운영의 spring.task.execution.shutdown.await-termination이 거치는 Boot 빌더 매핑으로 구성한다.
            context.registerBean(
                    "applicationTaskExecutor",
                    ThreadPoolTaskExecutor.class,
                    () -> new ThreadPoolTaskExecutorBuilder()
                            .awaitTermination(true)
                            .awaitTerminationPeriod(Duration.ofSeconds(5))
                            .configure(new ThreadPoolTaskExecutor() {
                                @Override
                                public void shutdown() {
                                    shutdownStarted.countDown();
                                    super.shutdown();
                                }
                            }));
            // 의존 관계가 없는 자원은 executor보다 나중에 생성되면 destroy에서는 먼저 닫힌다.
            context.registerBean("databaseResource", AutoCloseable.class, () -> () -> resourceClosed.set(true));
            context.registerBean(ContractOcrAsyncShutdownLifecycle.class);
            context.refresh();
            context.getBean(ThreadPoolTaskExecutor.class).execute(() -> {
                taskStarted.countDown();
                try {
                    wroteResultWithOpenResource.set(finishTask.await(5, TimeUnit.SECONDS) && !resourceClosed.get());
                } catch (InterruptedException interruption) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(taskStarted.await(2, TimeUnit.SECONDS)).isTrue();
            context.getBean(ThreadPoolTaskExecutor.class)
                    .execute(() -> queuedTaskWroteResultWithOpenResource.set(!resourceClosed.get()));

            CompletableFuture<Void> closing = CompletableFuture.runAsync(context::close);
            try {
                assertThat(shutdownStarted.await(2, TimeUnit.SECONDS)).isTrue();
            } finally {
                finishTask.countDown();
            }
            closing.get(5, TimeUnit.SECONDS);

            assertThat(wroteResultWithOpenResource).isTrue();
            assertThat(queuedTaskWroteResultWithOpenResource).isTrue();
            assertThat(resourceClosed).isTrue();
        }
    }

    @Test
    @DisplayName("SimpleAsyncTaskExecutor에서 종료 전에 접수됐어도 아직 시작하지 않은 작업은 취소 상태를 유지한다")
    void keepsDelayedSimpleExecutorTasksCancelledAfterShutdown() {
        class DelayedExecutor extends SimpleAsyncTaskExecutor {

            private Runnable accepted;

            @Override
            protected void doExecute(Runnable task) {
                accepted = task;
            }
        }
        DelayedExecutor executor = new DelayedExecutor();
        executor.setTaskTerminationTimeout(100);
        AtomicBoolean executed = new AtomicBoolean();
        executor.execute(() -> executed.set(true));
        ContractOcrAsyncShutdownLifecycle lifecycle = new ContractOcrAsyncShutdownLifecycle(executor);
        lifecycle.start();

        lifecycle.stop();
        executor.close();

        assertThatThrownBy(executor.accepted::run).isInstanceOf(CancellationException.class);
        assertThat(executed).isFalse();
    }
}
