package com.landy.batch.notification.presentation;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_JOB_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willAnswer;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.logging.ScheduledFailureRecorder;
import com.landy.core.global.logging.LogContext;

@ExtendWith(MockitoExtension.class)
class DailyNotificationSchedulerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-05-05T00:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 5, 5);

    @Mock
    private DateBasedBatchJobLauncher jobLauncher;

    @Mock
    private ScheduledFailureRecorder scheduledFailureRecorder;

    @Test
    void everyRetryUsesUniqueTraceAndClearsContext() {
        List<String> traceIds = new ArrayList<>();
        List<String> userIds = new ArrayList<>();
        willAnswer(invocation -> {
                    traceIds.add(MDC.get(LogContext.TRACE_ID));
                    userIds.add(MDC.get(LogContext.USER_ID));
                    return null;
                })
                .given(jobLauncher)
                .launch(DAILY_NOTIFICATION_JOB_NAME, TARGET_DATE);
        DailyNotificationScheduler scheduler = scheduler();
        // 재사용되는 스레드에 남은 이전 문맥이 batch 로그에 섞이지 않아야 한다.
        LogContext.putUserId(42L);

        scheduler.runRetryNotificationJob();
        scheduler.runRetryNotificationJob();

        assertThat(traceIds)
                .hasSize(2)
                .allSatisfy(traceId -> assertThat(traceId).startsWith("retry-notification-"))
                .doesNotHaveDuplicates();
        assertThat(userIds).hasSize(2).containsOnlyNulls();
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    private DailyNotificationScheduler scheduler() {
        return new DailyNotificationScheduler(jobLauncher, new ScheduledBatchTrigger(scheduledFailureRecorder, CLOCK));
    }
}
