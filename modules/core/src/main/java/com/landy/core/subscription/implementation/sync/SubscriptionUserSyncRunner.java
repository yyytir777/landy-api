package com.landy.core.subscription.implementation.sync;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncDispatcher.SyncOutcome;

/**
 * 구매·복원 뒤 사용자 요청의 원천 확인을 응답 제한 시간 안에서만 기다린다.
 *
 * <p>원천 조회는 환경마다 최대 {@code revenuecat.operation-deadline}까지 걸릴 수 있어 모바일 요청 제한 시간(15초)을 넘길 수
 * 있다. 그러면 서버는 혜택을 확정했는데 앱은 확인 실패로 안내한다. 요청 적재는 호출 스레드에서 커밋하고 조회는 비동기
 * 실행기에 맡긴 뒤, 제한 시간 안에 끝나지 않으면 확인 중(202)으로 응답한다. 앱은 확인 중인 동안 현재 상태를 다시 읽고,
 * 조회는 그대로 이어진다.
 */
@Slf4j
@Component
public class SubscriptionUserSyncRunner {

    /** 모바일 요청 제한 시간(15초)보다 짧게 두어 네트워크 왕복과 응답 조립 시간을 남긴다. */
    static final Duration USER_RESPONSE_WAIT = Duration.ofSeconds(8);

    private final SubscriptionSyncDispatcher subscriptionSyncDispatcher;
    private final AsyncTaskExecutor applicationTaskExecutor;
    private final Duration responseWait;

    @Autowired
    public SubscriptionUserSyncRunner(
            SubscriptionSyncDispatcher subscriptionSyncDispatcher,
            @Qualifier("applicationTaskExecutor") AsyncTaskExecutor applicationTaskExecutor) {
        this(subscriptionSyncDispatcher, applicationTaskExecutor, USER_RESPONSE_WAIT);
    }

    SubscriptionUserSyncRunner(
            SubscriptionSyncDispatcher subscriptionSyncDispatcher,
            AsyncTaskExecutor applicationTaskExecutor,
            Duration responseWait) {
        this.subscriptionSyncDispatcher = subscriptionSyncDispatcher;
        this.applicationTaskExecutor = applicationTaskExecutor;
        this.responseWait = responseWait;
    }

    public SyncOutcome synchronize(Long userId, String requestKey) {
        List<SubscriptionEnvironment> environments = subscriptionSyncDispatcher.enqueue(userId, requestKey);
        Future<?> work;
        try {
            work = applicationTaskExecutor.submit(
                    () -> subscriptionSyncDispatcher.processRequested(userId, environments));
        } catch (TaskRejectedException exception) {
            // 요청은 이미 커밋돼 있어 배치가 처리한다. 지금 실패로 알리면 결제한 사용자가 다시 구매를 시도할 수 있다.
            log.warn("구독 확인 비동기 처리 거절: 저장된 요청을 배치가 이어서 처리합니다.");
            return new SyncOutcome(true);
        }
        try {
            work.get(responseWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            return new SyncOutcome(true);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new SyncOutcome(true);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException(exception.getCause());
        }
        return subscriptionSyncDispatcher.outcome(userId, environments);
    }
}
