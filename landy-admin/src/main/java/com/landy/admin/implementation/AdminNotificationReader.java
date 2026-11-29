package com.landy.admin.implementation;

import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminNotificationSearchCriteria;
import com.landy.admin.application.dto.AdminOutboxSearchCriteria;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.infra.persistence.AdminNotificationOutboxQueryRepository;
import com.landy.admin.infra.persistence.AdminNotificationQueryRepository;

@Component
@RequiredArgsConstructor
public class AdminNotificationReader {

    private static final Sort OUTBOX_SORT = Sort.by(Sort.Direction.DESC, "notificationOutboxEventId");
    private static final Sort NOTIFICATION_SORT = Sort.by(Sort.Direction.DESC, "notificationId");
    private static final Set<String> NOTIFICATION_FIELDS = Set.of("notificationId", "createdAt", "targetDate");
    private static final Set<String> OUTBOX_FIELDS =
            Set.of("notificationOutboxEventId", "createdAt", "sentAt", "lastAttemptedAt");

    private final AdminNotificationOutboxQueryRepository adminNotificationOutboxQueryRepository;
    private final AdminNotificationQueryRepository adminNotificationQueryRepository;

    /** 발송 상태·오류별 운영 점검을 위해 사용자 조건의 outbox를 최신 ID 순으로 조회한다. */
    public Page<AdminNotificationOutbox> findOutboxes(
            Long userId, AdminNotificationDeliveryStatus status, String errorCode, Pageable pageable) {
        Pageable outboxPage = AdminPageSort.normalize(pageable, OUTBOX_SORT, OUTBOX_FIELDS);
        return adminNotificationOutboxQueryRepository.findAllByAdminFilter(userId, status, errorCode, outboxPage);
    }

    /** 사용자·알림 종류·읽음 여부에 맞는 수신함 기록을 최신 ID 순으로 조회한다. */
    public Page<AdminNotification> findNotifications(
            Long userId, AdminNotificationType type, Boolean isRead, Pageable pageable) {
        Pageable notificationPage = AdminPageSort.normalize(pageable, NOTIFICATION_SORT, NOTIFICATION_FIELDS);
        return adminNotificationQueryRepository.findAllByAdminFilter(userId, type, isRead, notificationPage);
    }

    public Page<AdminNotification> findNotifications(
            Long userId,
            AdminNotificationType type,
            Boolean isRead,
            AdminNotificationSearchCriteria search,
            Pageable pageable) {
        AdminSearchDates.validate(search.createdFrom(), search.createdTo());
        AdminSearchDates.validate(search.targetFrom(), search.targetTo());
        Pageable notificationPage = AdminPageSort.normalize(pageable, NOTIFICATION_SORT, NOTIFICATION_FIELDS);
        return adminNotificationQueryRepository.findAllByAdminFilter(
                userId,
                type,
                isRead,
                search.notificationId(),
                search.tenantId(),
                AdminSearchTerms.textPattern(search.keyword()),
                AdminSearchDates.start(search.createdFrom()),
                AdminSearchDates.endExclusive(search.createdTo()),
                search.targetFrom(),
                search.targetTo(),
                notificationPage);
    }

    public Page<AdminNotificationOutbox> findOutboxes(
            Long userId,
            AdminNotificationDeliveryStatus status,
            String errorCode,
            AdminOutboxSearchCriteria search,
            Pageable pageable) {
        AdminSearchDates.validate(search.lastAttemptedFrom(), search.lastAttemptedTo());
        AdminSearchDates.validate(search.sentFrom(), search.sentTo());
        Pageable outboxPage = AdminPageSort.normalize(pageable, OUTBOX_SORT, OUTBOX_FIELDS);
        return adminNotificationOutboxQueryRepository.findAllByAdminFilter(
                userId,
                status,
                errorCode,
                search.notificationId(),
                search.fcmTokenId(),
                AdminSearchDates.start(search.lastAttemptedFrom()),
                AdminSearchDates.endExclusive(search.lastAttemptedTo()),
                AdminSearchDates.start(search.sentFrom()),
                AdminSearchDates.endExclusive(search.sentTo()),
                outboxPage);
    }
}
