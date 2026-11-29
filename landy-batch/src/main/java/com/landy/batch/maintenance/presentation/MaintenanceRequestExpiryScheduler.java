package com.landy.batch.maintenance.presentation;

import static com.landy.batch.maintenance.infra.batch.requestexpiry.MaintenanceRequestExpiryJobConfig.MAINTENANCE_REQUEST_EXPIRY_JOB_NAME;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTask;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerTaskProvider;

/** 집수리 요청 만료의 실행 시각과 활성 여부를 DB 스케줄에 맡긴다. 기본 발화 시각은 Asia/Seoul 03:30이다. */
@Component
@RequiredArgsConstructor
public class MaintenanceRequestExpiryScheduler implements BatchTriggerTaskProvider {

    private final DateBasedBatchJobLauncher dateBasedBatchJobLauncher;
    private final ScheduledBatchTrigger scheduledBatchTrigger;

    /** DB 스케줄 변경을 공통 예약기가 반영할 수 있도록 한 개의 실행 동작을 제공한다. */
    @Override
    public List<BatchTriggerTask> batchTriggerTasks() {
        return List.of(new BatchTriggerTask(BatchScheduleKey.MAINTENANCE_REQUEST_EXPIRY, this::runRequestExpiryJob));
    }

    /** 같은 날짜의 중복 실행은 공통 launcher의 JobInstance와 시작 잠금으로 방지한다. */
    public void runRequestExpiryJob() {
        scheduledBatchTrigger.trigger(
                "maintenance-request-expiry",
                "집수리 요청 만료",
                date -> dateBasedBatchJobLauncher.launch(MAINTENANCE_REQUEST_EXPIRY_JOB_NAME, date));
    }
}
