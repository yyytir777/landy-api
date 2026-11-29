package com.landy.batch.rental.alimtalk.presentation;

import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkJobConfig.DUE_ALIMTALK_JOB_NAME;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTask;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTaskProvider;

/**
 * 납부일 알림톡 Job의 정시·재시작 trigger를 등록한다.
 *
 * <p>실행 시각은 여기에 박지 않는다. {@code batch_schedules} 행이 소유하고 어드민이 바꾼다.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "alimtalk.schedule.enabled", havingValue = "true", matchIfMissing = true)
public class DueAlimtalkScheduler implements BatchTriggerTaskProvider {

    private static final String DUE_ALIMTALK_LABEL = "납부일 알림톡";

    private final DateBasedBatchJobLauncher jobLauncher;
    private final ScheduledBatchTrigger batchTrigger;

    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(
                new BatchTriggerTask(BatchScheduleKey.DUE_ALIMTALK, this::sendDueAlimtalk),
                new BatchTriggerTask(BatchScheduleKey.DUE_ALIMTALK_RETRY, this::retryDueAlimtalk));
    }

    public void sendDueAlimtalk() {
        batchTrigger.trigger(
                "due-alimtalk", DUE_ALIMTALK_LABEL, date -> jobLauncher.launch(DUE_ALIMTALK_JOB_NAME, date));
    }

    public void retryDueAlimtalk() {
        batchTrigger.triggerRestart(
                "retry-due-alimtalk", DUE_ALIMTALK_LABEL, date -> jobLauncher.launch(DUE_ALIMTALK_JOB_NAME, date));
    }
}
