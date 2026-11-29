package com.landy.batch.global.infra.batch.schedule;

import java.util.Objects;

import com.landy.batch.global.domain.batch.BatchScheduleKey;

/** 스케줄 키 하나에 묶이는 실행 단위다. 실행 본문은 각 도메인 스케줄러가 소유한다. */
public record BatchTriggerTask(BatchScheduleKey scheduleKey, Runnable action) {

    public BatchTriggerTask {
        Objects.requireNonNull(scheduleKey, "scheduleKey는 필수입니다.");
        Objects.requireNonNull(action, "action은 필수입니다.");
    }
}
