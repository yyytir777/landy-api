package com.landy.batch.notification.application;

import java.time.LocalDate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.implementation.DailyNotificationAppender;
import com.landy.batch.notification.implementation.DailyNotificationReader;

/** 준비는 읽기 트랜잭션으로, 저장은 사용자별 독립 커밋으로 분리해 한 사용자의 실패를 격리한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DailyNotificationGenerator {

    private final DailyNotificationReader dailyNotificationReader;
    private final DailyNotificationAppender dailyNotificationAppender;

    /** 기준일의 사용자 설정·청구·기존 알림을 읽어 저장 후보를 준비한다. 이 단계에서는 알림이나 outbox를 기록하지 않는다. */
    public PreparedDailyNotificationUser prepareForUser(Long userId, LocalDate today) {
        return dailyNotificationReader.prepareForUser(userId, today);
    }

    /** 준비된 사용자 한 명의 알림과 기기별 outbox를 같은 트랜잭션으로 저장하고 생성 알림 수를 반환한다. */
    @Transactional
    public int createPrepared(PreparedDailyNotificationUser prepared) {
        return dailyNotificationAppender.append(prepared);
    }
}
