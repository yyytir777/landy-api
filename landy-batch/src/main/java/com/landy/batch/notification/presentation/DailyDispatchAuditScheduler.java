package com.landy.batch.notification.presentation;

import static com.landy.batch.notification.infra.batch.dailydispatchaudit.DailyDispatchAuditJobConfig.DAILY_DISPATCH_AUDIT_JOB_NAME;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTask;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTaskProvider;

/**
 * 알림과 알림톡에 남은 미해결 발송을 점검하는 일일 trigger다.
 *
 * <p>신규 발송을 꺼도 이미 남은 outbox는 점검해야 하므로 채널별 발송 스위치를 따르지 않는다.
 * 점검 자체의 실행 여부와 시각은 {@code DAILY_DISPATCH_AUDIT}의 DB 스케줄이 결정한다.
 */
@Component
@RequiredArgsConstructor
public class DailyDispatchAuditScheduler implements BatchTriggerTaskProvider {

    private final DateBasedBatchJobLauncher jobLauncher;
    private final ScheduledBatchTrigger batchTrigger;

    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(new BatchTriggerTask(BatchScheduleKey.DAILY_DISPATCH_AUDIT, this::runDailyDispatchAuditJob));
    }

    public void runDailyDispatchAuditJob() {
        batchTrigger.trigger(
                "daily-dispatch-audit", "일일 발송 점검", date -> jobLauncher.launch(DAILY_DISPATCH_AUDIT_JOB_NAME, date));
    }
}
