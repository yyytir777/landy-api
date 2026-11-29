package com.landy.batch.notification.presentation;

import static com.landy.batch.notification.infra.batch.silentwakeup.SilentWakeupJobConfig.SILENT_WAKEUP_JOB_NAME;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTask;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTaskProvider;

@Component
@RequiredArgsConstructor
// notification.schedule.enabled는 예약 발송 전체를 끄는 기존 스위치라 silent wakeup도 함께 멈춘다.
@ConditionalOnProperty(
        name = {"notification.schedule.enabled", "fcm.silent-wakeup.enabled"},
        havingValue = "true",
        matchIfMissing = true)
public class SilentWakeupScheduler implements BatchTriggerTaskProvider {

    private static final String LABEL = "silent wakeup";

    private final DateBasedBatchJobLauncher jobLauncher;
    private final ScheduledBatchTrigger batchTrigger;

    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(new BatchTriggerTask(BatchScheduleKey.SILENT_WAKEUP, this::sendSilentWakeup));
    }

    public void sendSilentWakeup() {
        batchTrigger.trigger("silent-wakeup", LABEL, date -> jobLauncher.launch(SILENT_WAKEUP_JOB_NAME, date));
    }
}
