package com.landy.core.global.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ExecutorConfigurationSupport;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 일반 비동기 작업을 bean 파괴 전에 마쳐 결과 기록에 필요한 DB·외부 클라이언트를 살아 있게 유지한다.
 *
 * <p>{@code await-termination=true}인 executor는 자체 lifecycle stop을 건너뛰고 destroy에서만 기다린다.
 * 그때는 주입 관계가 없는 DataSource나 EntityManagerFactory가 이미 닫혔을 수 있다. 웹 요청이 종료된 뒤
 * lifecycle 단계에서 같은 종료 대기를 먼저 수행하면, 실행 중인 작업과 대기열이 자원 종료보다 앞서 마무리된다.
 * 제한 시간을 넘긴 작업까지 완료를 보장하지는 않는다.
 */
@Component
public class AsyncShutdownLifecycle implements SmartLifecycle {

    private final Runnable shutdown;
    private volatile boolean running;

    public AsyncShutdownLifecycle(@Qualifier("applicationTaskExecutor") AsyncTaskExecutor executor) {
        this.shutdown = switch (executor) {
            case ThreadPoolTaskExecutor threadPool ->
                () -> {
                    threadPool.shutdown();
                    // destroy에서 같은 timeout을 다시 기다려 호스트 stop 예산을 두 번 쓰지 않는다.
                    threadPool.setAwaitTerminationMillis(0);
                };
            // close는 재호출을 자체적으로 무시한다. timeout을 0으로 바꾸면 지연 task의 취소 추적도 사라진다.
            case SimpleAsyncTaskExecutor simple -> simple::close;
            default -> throw new IllegalArgumentException("종료 대기를 지원하지 않는 applicationTaskExecutor입니다.");
        };
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        if (running) {
            shutdown.run();
            running = false;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isPauseable() {
        // shutdown은 되돌릴 수 없다. 테스트 캐시의 pause/restart에서는 실행기를 닫지 않고,
        // context close의 lifecycle 종료 대기는 그대로 수행한다.
        return false;
    }

    @Override
    public int getPhase() {
        return ExecutorConfigurationSupport.DEFAULT_PHASE;
    }
}
