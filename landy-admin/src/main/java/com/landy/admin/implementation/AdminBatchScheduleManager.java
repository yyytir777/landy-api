package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminBatchScheduleSummary;
import com.landy.admin.application.dto.AdminUpdateBatchScheduleCommand;
import com.landy.admin.domain.entity.AdminBatchSchedule;
import com.landy.admin.domain.type.AdminBatchScheduleKey;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminBatchScheduleRepository;

/** 실행 설정을 검증·저장한다. 호출 유스케이스의 트랜잭션에 참여하며 실제 예약 반영은 배치의 DB 동기화가 담당한다. */
@Component
@RequiredArgsConstructor
public class AdminBatchScheduleManager {

    private final AdminBatchScheduleRepository scheduleRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 알려진 예약 키의 저장 설정을 읽고 현재 시각 이후의 예상 실행 시각을 덧붙인다. */
    public List<AdminBatchScheduleSummary> readSchedules() {
        return scheduleRepository
                .findAllByScheduleKeyInOrderByScheduleKeyAsc(List.of(AdminBatchScheduleKey.values()))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    /** 예약 키와 cron을 검증해 저장한다. 같은 프로세스에 배치가 있어도 직접 호출하지 않는다. */
    public AdminBatchScheduleSummary change(String key, AdminUpdateBatchScheduleCommand command) {
        AdminBatchSchedule schedule = scheduleRepository
                .findByScheduleKey(toScheduleKey(key))
                .orElseThrow(() -> AdminException.of(AdminErrorCode.BATCH_SCHEDULE_NOT_FOUND));
        try {
            schedule.changeSchedule(command.cronExpression(), command.enabled());
        } catch (IllegalArgumentException exception) {
            throw AdminException.of(AdminErrorCode.BATCH_CRON_INVALID, exception);
        }
        scheduleRepository.save(schedule);
        return toSummary(schedule);
    }

    /** 경로 키는 enum 이름과 정확히 같아야 한다. 모르는 키는 DB를 조회하지 않고 행이 없는 예약과 같은 오류로 답한다. */
    private static AdminBatchScheduleKey toScheduleKey(String key) {
        return Arrays.stream(AdminBatchScheduleKey.values())
                .filter(scheduleKey -> scheduleKey.name().equals(key))
                .findFirst()
                .orElseThrow(() -> AdminException.of(AdminErrorCode.BATCH_SCHEDULE_NOT_FOUND));
    }

    /** 저장 cron과 서비스 시간대로 예상 시각을 계산한다. 실행기의 반영 여부나 실제 실행을 보장하는 값은 아니다. */
    private AdminBatchScheduleSummary toSummary(AdminBatchSchedule schedule) {
        LocalDateTime nextExecutionAt = null;
        if (schedule.isEnabled()) {
            CronExpression cronExpression = CronExpression.parse(schedule.getCronExpression());
            ZonedDateTime nextExecution = cronExpression.next(ZonedDateTime.now(clock));
            if (nextExecution != null) {
                nextExecutionAt = nextExecution.toLocalDateTime();
            }
        }
        return AdminBatchScheduleSummary.of(schedule, nextExecutionAt);
    }
}
