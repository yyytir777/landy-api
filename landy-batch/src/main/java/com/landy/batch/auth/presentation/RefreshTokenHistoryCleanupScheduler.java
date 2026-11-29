package com.landy.batch.auth.presentation;

import static com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup.RefreshTokenHistoryCleanupJobConfig.REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME;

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
@ConditionalOnProperty(name = "jwt.refresh-cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class RefreshTokenHistoryCleanupScheduler implements BatchTriggerTaskProvider {

    private static final String LABEL = "refresh token 이력 정리";

    private final DateBasedBatchJobLauncher jobLauncher;
    private final ScheduledBatchTrigger batchTrigger;

    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(new BatchTriggerTask(
                BatchScheduleKey.REFRESH_TOKEN_HISTORY_CLEANUP, this::runRefreshTokenHistoryCleanupJob));
    }

    public void runRefreshTokenHistoryCleanupJob() {
        batchTrigger.trigger(
                "refresh-token-history-cleanup",
                LABEL,
                date -> jobLauncher.launch(REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME, date));
    }
}
