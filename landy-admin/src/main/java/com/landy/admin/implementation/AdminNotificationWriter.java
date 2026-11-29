package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminCreatedCustomNotification;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminNotificationOutboxQueryRepository;
import com.landy.admin.infra.persistence.AdminNotificationRepository;

/**
 * 운영자가 보내는 CUSTOM 알림의 알림함 기록·발송 예약과 outbox 재처리를 저장한다. 적재한 알림과 outbox는 사용자 앱의 수신함과
 * 사용자 경로·배치의 발송기가 같은 행으로 읽는다.
 */
@Component
@RequiredArgsConstructor
public class AdminNotificationWriter {

    private final AdminNotificationRepository adminNotificationRepository;
    private final AdminNotificationOutboxWriter adminNotificationOutboxWriter;
    private final AdminNotificationOutboxQueryRepository adminNotificationOutboxQueryRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 관리자 메시지를 CUSTOM 알림으로 만들어 현재 날짜·시각과 함께 알림함에만 기록한다. 발송 예약은 만들지 않으며 트랜잭션은 호출자와 함께 유지한다. */
    public AdminNotification appendInbox(Long userId, String title, String body) {
        LocalDateTime now = LocalDateTime.now(clock);
        AdminNotification notification = AdminNotification.custom(userId, title, body, now);
        return adminNotificationRepository.save(notification);
    }

    /** 관리자 알림의 인앱 기록과 토큰별 outbox를 함께 저장하고 즉시 발송에 필요한 식별자 목록을 돌려준다. 사용자 존재 확인은 호출자가 마친 상태를 전제로 한다. */
    @Transactional
    public AdminCreatedCustomNotification appendWithOutboxes(Long userId, String title, String body) {
        AdminNotification notification = appendInbox(userId, title, body);
        // 별도 푸시 내용 없이 알림 제목·본문으로 보낸다.
        List<AdminNotificationOutbox> outboxes = adminNotificationOutboxWriter.writeForActiveTokens(notification, null);
        List<Long> outboxIds = outboxes.stream()
                .map(AdminNotificationOutbox::getNotificationOutboxEventId)
                .toList();
        return new AdminCreatedCustomNotification(notification.getNotificationId(), outboxIds);
    }

    /** 삭제되지 않은 outbox를 찾아 재처리 상태 전이를 적용한다. */
    public void requeueOutbox(Long outboxId) {
        AdminNotificationOutbox outbox = adminNotificationOutboxQueryRepository
                .findByNotificationOutboxEventIdAndDeletedAtIsNull(outboxId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.OUTBOX_NOT_FOUND));
        outbox.requeue();
    }
}
