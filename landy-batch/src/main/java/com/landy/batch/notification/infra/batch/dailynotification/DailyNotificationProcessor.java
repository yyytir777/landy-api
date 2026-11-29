package com.landy.batch.notification.infra.batch.dailynotification;

import java.time.LocalDate;
import java.util.Objects;

import org.springframework.batch.infrastructure.item.ItemProcessor;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;

/** 생성 조건을 검증하고 알림 내용을 준비한다. 준비 실패는 직접 잡아 writer가 집계할 결과로 전달한다. */
@Slf4j
public class DailyNotificationProcessor implements ItemProcessor<Long, PreparedDailyNotificationUser> {

    public static final String DAILY_NOTIFICATION_PROCESSOR_NAME = "dailyNotificationProcessor";

    private final DailyNotificationGenerator notificationGenerator;
    private final LocalDate targetDate;

    public DailyNotificationProcessor(DailyNotificationGenerator notificationGenerator, LocalDate targetDate) {
        this.notificationGenerator = Objects.requireNonNull(notificationGenerator, "notificationGenerator는 필수입니다.");
        this.targetDate = Objects.requireNonNull(targetDate, "targetDate는 필수입니다.");
    }

    @Override
    public PreparedDailyNotificationUser process(Long userId) {
        PreparedDailyNotificationUser prepared;
        try {
            prepared = notificationGenerator.prepareForUser(userId, targetDate);
        } catch (RuntimeException exception) {
            log.error("사용자 예약 알림 준비 실패: date={}, userId={}", targetDate, userId, exception);
            return PreparedDailyNotificationUser.failed(userId, targetDate);
        }
        // 정상적으로 보낼 알림이 없는 사용자는 Batch filterCount에만 반영한다.
        return prepared.decisionsByTenant().isEmpty() && !prepared.preparationFailed() ? null : prepared;
    }
}
