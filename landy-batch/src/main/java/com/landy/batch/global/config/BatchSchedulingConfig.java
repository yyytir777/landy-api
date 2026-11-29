package com.landy.batch.global.config;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** 날짜 기반 Job 발화와 예약 동기화의 생명주기 컴포넌트에 각각 전용 scheduler를 제공한다. */
@Configuration(proxyBeanMethods = false)
public class BatchSchedulingConfig {

    public static final String BATCH_TRIGGER_TASK_SCHEDULER = "batchTriggerTaskScheduler";
    public static final String BATCH_SCHEDULE_SYNC_TASK_SCHEDULER = "batchScheduleSyncTaskScheduler";

    /** 예약 동기화의 DB 조회 지연이 날짜 기반 Batch trigger 시각을 막지 않게 분리한다. */
    @Bean(name = BATCH_TRIGGER_TASK_SCHEDULER)
    ThreadPoolTaskScheduler batchTriggerTaskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(1).threadNamePrefix("batch-trigger-").build();
    }

    /** 기본 scheduler 없이 이 전용 빈에서 예약 동기화를 실행한다. */
    @Bean(name = BATCH_SCHEDULE_SYNC_TASK_SCHEDULER)
    ThreadPoolTaskScheduler batchScheduleSyncTaskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(1).threadNamePrefix("batch-schedule-sync-").build();
    }
}
