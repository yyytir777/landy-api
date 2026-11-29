package com.landy.batch.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class BatchExecutorConfigTest {

    @Test
    void rejectsAdditionalJobInsteadOfLeavingQueuedStartingExecution() throws Exception {
        ThreadPoolTaskExecutor batchExecutor = (ThreadPoolTaskExecutor) new BatchExecutorConfig().batchTaskExecutor();
        batchExecutor.initialize();
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        try {
            batchExecutor.execute(() -> {
                firstStarted.countDown();
                await(releaseFirst);
            });
            assertThat(firstStarted.await(2, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> batchExecutor.execute(() -> {})).isInstanceOf(TaskRejectedException.class);
            assertThat(batchExecutor.getThreadPoolExecutor().getQueue()).isEmpty();
        } finally {
            releaseFirst.countDown();
            batchExecutor.destroy();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("배치 executor 테스트 대기 시간을 초과했습니다.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("배치 executor 테스트 대기 중 인터럽트됐습니다.", exception);
        }
    }
}
