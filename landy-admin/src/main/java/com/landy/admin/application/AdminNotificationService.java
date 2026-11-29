package com.landy.admin.application;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminCreatedCustomNotification;
import com.landy.admin.application.dto.AdminDispatchNotificationsResponse;
import com.landy.admin.application.dto.AdminDispatchResult;
import com.landy.admin.application.dto.AdminDispatchSummary;
import com.landy.admin.application.dto.AdminNotificationListResponse;
import com.landy.admin.application.dto.AdminNotificationSearchCriteria;
import com.landy.admin.application.dto.AdminNotificationSummary;
import com.landy.admin.application.dto.AdminOutboxListResponse;
import com.landy.admin.application.dto.AdminOutboxSearchCriteria;
import com.landy.admin.application.dto.AdminOutboxSummary;
import com.landy.admin.application.dto.AdminSendNotificationCommand;
import com.landy.admin.application.dto.AdminSendNotificationResponse;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.implementation.AdminNotificationOutboxDispatcher;
import com.landy.admin.implementation.AdminNotificationReader;
import com.landy.admin.implementation.AdminNotificationWriter;
import com.landy.admin.implementation.AdminUserReader;

@Service
@RequiredArgsConstructor
public class AdminNotificationService {

    private static final int MAX_DISPATCH_SIZE = 100;

    private final AdminNotificationReader adminNotificationReader;
    private final AdminNotificationWriter adminNotificationWriter;
    private final AdminUserReader adminUserReader;
    private final AdminNotificationOutboxDispatcher adminNotificationOutboxDispatcher;

    /** 사용자·발송 상태·오류 코드로 발송 대기열을 조회해 운영자가 실패와 재처리 대상을 확인하게 한다. */
    @Transactional(readOnly = true)
    public AdminOutboxListResponse getOutboxes(
            Long userId, AdminNotificationDeliveryStatus status, String errorCode, Pageable pageable) {
        Page<AdminNotificationOutbox> outboxPage =
                adminNotificationReader.findOutboxes(userId, status, errorCode, pageable);
        Page<AdminOutboxSummary> outboxSummaries = outboxPage.map(AdminOutboxSummary::from);
        return AdminOutboxListResponse.from(outboxSummaries);
    }

    /** 사용자·알림 종류·읽음 여부로 수신함 기록을 조회해 발송 대기열과 구분해 확인하게 한다. */
    @Transactional(readOnly = true)
    public AdminNotificationListResponse getNotifications(
            Long userId, AdminNotificationType type, Boolean isRead, Pageable pageable) {
        Page<AdminNotification> notificationPage =
                adminNotificationReader.findNotifications(userId, type, isRead, pageable);
        Page<AdminNotificationSummary> notificationSummaries = notificationPage.map(AdminNotificationSummary::from);
        return AdminNotificationListResponse.from(notificationSummaries);
    }

    // 트랜잭션 없음: 발송 작업이 선점 커밋·FCM 호출·결과 기록을 분리한다
    /** 최대 100건의 대기열을 선점·발송·결과 기록 단계로 처리하고 선점 및 발송 결과 집계를 반환한다. 외부 FCM 호출을 감싸는 트랜잭션은 열지 않는다. */
    public AdminDispatchNotificationsResponse dispatchNotifications(int size) {
        int clampedSize = Math.min(size, MAX_DISPATCH_SIZE);
        AdminDispatchSummary dispatchSummary = adminNotificationOutboxDispatcher.dispatchBatch(clampedSize);
        return AdminDispatchNotificationsResponse.from(dispatchSummary);
    }

    /** 운영자가 선택한 실패·건너뜀 outbox를 다시 발송할 수 있는 대기 상태로 바꾼다. */
    @Transactional
    public void requeueOutbox(Long outboxId) {
        adminNotificationWriter.requeueOutbox(outboxId);
    }

    /** 삭제되지 않은 대상 사용자를 확인하고 알림과 outbox를 먼저 커밋한 뒤 즉시 발송한다. 발송 결과별 건수를 반환해 저장 성공과 전송 성공을 구분한다. */
    public AdminSendNotificationResponse sendCustom(AdminSendNotificationCommand command) {
        // 어드민이 지정한 타인 userId는 인증 경계를 거치지 않으므로 여기서 검증한다(§5-3).
        adminUserReader.requireActive(command.userId());

        // 저장은 관리자 알림 기록 작업의 트랜잭션으로 커밋하고, FCM 발송(외부 I/O)은 트랜잭션 밖에서 수행한다
        AdminCreatedCustomNotification createdNotification =
                adminNotificationWriter.appendWithOutboxes(command.userId(), command.title(), command.body());

        AdminDispatchResult dispatchResult =
                adminNotificationOutboxDispatcher.dispatchSpecific(createdNotification.outboxIds());
        return AdminSendNotificationResponse.of(
                createdNotification.notificationId(),
                dispatchResult.sent(),
                dispatchResult.failed(),
                dispatchResult.skipped(),
                dispatchResult.alreadyClaimed());
    }

    @Transactional(readOnly = true)
    public AdminNotificationListResponse getNotifications(
            Long userId,
            AdminNotificationType type,
            Boolean isRead,
            AdminNotificationSearchCriteria search,
            Pageable pageable) {
        if (search.isEmpty()) return getNotifications(userId, type, isRead, pageable);
        Page<AdminNotification> notificationPage =
                adminNotificationReader.findNotifications(userId, type, isRead, search, pageable);
        Page<AdminNotificationSummary> summaries = notificationPage.map(AdminNotificationSummary::from);
        return AdminNotificationListResponse.from(summaries);
    }

    @Transactional(readOnly = true)
    public AdminOutboxListResponse getOutboxes(
            Long userId,
            AdminNotificationDeliveryStatus status,
            String errorCode,
            AdminOutboxSearchCriteria search,
            Pageable pageable) {
        if (search.isEmpty()) return getOutboxes(userId, status, errorCode, pageable);
        Page<AdminNotificationOutbox> outboxPage =
                adminNotificationReader.findOutboxes(userId, status, errorCode, search, pageable);
        Page<AdminOutboxSummary> summaries = outboxPage.map(AdminOutboxSummary::from);
        return AdminOutboxListResponse.from(summaries);
    }
}
