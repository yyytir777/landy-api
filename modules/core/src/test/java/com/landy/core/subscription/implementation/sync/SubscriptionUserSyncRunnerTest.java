package com.landy.core.subscription.implementation.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncDispatcher.SyncOutcome;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 원천 확인이 모바일 요청 제한 시간을 넘겨도 오류 대신 확인 중으로 응답하고 확인은 이어진다. */
class SubscriptionUserSyncRunnerTest {

    private static final Long USER_ID = 1L;
    private static final List<SubscriptionEnvironment> ENVIRONMENTS = List.of(SubscriptionEnvironment.PRODUCTION);

    private final SubscriptionSyncDispatcher dispatcher = mock(SubscriptionSyncDispatcher.class);
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

    SubscriptionUserSyncRunnerTest() {
        executor.initialize();
        given(dispatcher.enqueue(USER_ID, "purchase")).willReturn(ENVIRONMENTS);
    }

    @AfterEach
    void shutdown() {
        executor.shutdown();
    }

    @Test
    void returnsTheProcessedOutcomeWhenTheProviderAnswersWithinTheWait() {
        given(dispatcher.outcome(USER_ID, ENVIRONMENTS)).willReturn(new SyncOutcome(false));

        SyncOutcome outcome = runner(Duration.ofSeconds(5)).synchronize(USER_ID, "purchase");

        assertThat(outcome.pending()).isFalse();
        verify(dispatcher).processRequested(USER_ID, ENVIRONMENTS);
    }

    @Test
    void slowProviderAnswersPendingWhileTheVerificationKeepsRunning() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        willAnswer(invocation -> {
                    release.await(5, TimeUnit.SECONDS);
                    finished.countDown();
                    return null;
                })
                .given(dispatcher)
                .processRequested(USER_ID, ENVIRONMENTS);

        SyncOutcome outcome = runner(Duration.ofMillis(50)).synchronize(USER_ID, "purchase");

        assertThat(outcome.pending()).isTrue();
        verify(dispatcher, never()).outcome(any(), any());
        release.countDown();
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void providerFailureWithinTheWaitKeepsTheVerificationUnavailableError() {
        willThrow(BusinessException.of(ErrorCode.SUBSCRIPTION_SYNC_UNAVAILABLE))
                .given(dispatcher)
                .processRequested(USER_ID, ENVIRONMENTS);

        assertThatThrownBy(() -> runner(Duration.ofSeconds(5)).synchronize(USER_ID, "purchase"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_SYNC_UNAVAILABLE));
    }

    @Test
    void rejectedBackgroundWorkLeavesTheStoredRequestPendingForTheBatch() {
        AsyncTaskExecutor rejecting = mock(AsyncTaskExecutor.class);
        given(rejecting.submit(any(Runnable.class))).willThrow(new TaskRejectedException("full"));

        SyncOutcome outcome = new SubscriptionUserSyncRunner(dispatcher, rejecting, Duration.ofSeconds(5))
                .synchronize(USER_ID, "purchase");

        assertThat(outcome.pending()).isTrue();
        verify(dispatcher).enqueue(USER_ID, "purchase");
    }

    private SubscriptionUserSyncRunner runner(Duration wait) {
        return new SubscriptionUserSyncRunner(dispatcher, executor, wait);
    }
}
