package com.landy.batch.notification.presentation;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_JOB_NAME;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTask;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTaskProvider;

/** 날짜를 정해 일일 알림 Job의 최초 실행과 같은 날짜 재시작만 요청하는 trigger다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "notification.schedule.enabled", havingValue = "true", matchIfMissing = true)
public class DailyNotificationScheduler implements BatchTriggerTaskProvider {

    private static final String LABEL = "일일 알림";

    private final DateBasedBatchJobLauncher jobLauncher;
    private final ScheduledBatchTrigger batchTrigger;

    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(
                new BatchTriggerTask(BatchScheduleKey.DAILY_NOTIFICATION, this::runDailyNotificationJob),
                new BatchTriggerTask(BatchScheduleKey.DAILY_NOTIFICATION_RETRY, this::runRetryNotificationJob));
    }

    public void runDailyNotificationJob() {
        batchTrigger.trigger(
                "daily-notification", LABEL, date -> jobLauncher.launch(DAILY_NOTIFICATION_JOB_NAME, date));
    }

    public void runRetryNotificationJob() {
        batchTrigger.triggerRestart(
                "retry-notification", LABEL, date -> jobLauncher.launch(DAILY_NOTIFICATION_JOB_NAME, date));
    }
}
