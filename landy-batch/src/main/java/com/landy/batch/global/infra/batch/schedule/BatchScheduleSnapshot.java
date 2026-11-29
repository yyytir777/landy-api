package com.landy.batch.global.infra.batch.schedule;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.persistence.BatchSchedule;

/** 스케줄러가 등록에 사용하는 값이다. DB 행이 없으면 enum 기본값으로 채운다. */
public record BatchScheduleSnapshot(BatchScheduleKey scheduleKey, String cronExpression, boolean enabled) {

    public static BatchScheduleSnapshot fallback(BatchScheduleKey scheduleKey) {
        return new BatchScheduleSnapshot(scheduleKey, scheduleKey.getDefaultCronExpression(), true);
    }

    public static BatchScheduleSnapshot from(BatchSchedule schedule) {
        return new BatchScheduleSnapshot(schedule.getScheduleKey(), schedule.getCronExpression(), schedule.isEnabled());
    }
}
