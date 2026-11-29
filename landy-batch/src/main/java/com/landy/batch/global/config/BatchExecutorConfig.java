package com.landy.batch.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.landy.core.global.logging.MdcTaskDecorator;

/**
 * 웹 요청과 분리된 Batch 실행 자원을 제공한다.
 *
 * <p>각 Job의 실행 시간을 분리하고 worker는 1개로 제한해 DB·외부 I/O 작업을 한 JVM에서 직렬화한다. 같은 Job의 실행
 * 생성은 PostgreSQL advisory lock으로 직렬화한다. worker가 실행 중이면 추가 Job은 대기열에 넣지 않고 거절해, 종료 시
 * 실행되지 않은 {@code STARTING} execution이 남지 않게 한다. Spring Batch가 거절된 execution을 {@code FAILED}로
 * 기록하면 각 Job의 다음 trigger가 같은 식별 파라미터로 재시작한다.
 */
@Configuration(proxyBeanMethods = false)
public class BatchExecutorConfig {

    public static final String BATCH_TASK_EXECUTOR = "batchTaskExecutor";

    @Bean(name = BATCH_TASK_EXECUTOR)
    ThreadPoolTaskExecutor batchTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("batch-job-");
        executor.setTaskDecorator(new MdcTaskDecorator());
        // 종료 시 실행 중 Job을 interrupt한 뒤, 실패 상태/checkpoint를 DB에 기록할 시간을 준다.
        // graceful completion을 기다리면 timeout 뒤에도 worker가 살아 의존 bean 종료와 경합할 수 있다.
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }
}
