package com.landy.core.notification.implementation;

import java.util.List;

import org.springframework.data.domain.Slice;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.NotificationResponse;
import com.landy.usecases.notification.application.type.ExternalNotificationType;

/** 소유권 확인이 끝난 알림과 페이지 메타데이터를 공개 응답으로 변환한다. */
public final class NotificationResponseMapper {

    private NotificationResponseMapper() {}

    /** 기존 유효 연체 일수와 읽음 상태를 유지하면서 엔티티를 응답 값으로 변환한다. */
    public static NotificationResponse toNotificationResponse(Notification notification) {
        ExternalNotificationType type = NotificationContractMapper.toContract(notification.getType());
        return NotificationResponse.of(
                notification.getNotificationId(),
                notification.getTenantId(),
                notification.getTitle(),
                notification.getContent(),
                type,
                notification.getTargetDate(),
                notification.getEffectiveDaysAfterDueDate(),
                notification.getIsRead(),
                notification.getSentAt());
    }

    /** 알림 순서와 다음 페이지 여부를 보존하고 0부터 시작하는 조회 페이지를 API의 1 기준으로 변환한다. */
    public static NotificationListResponse toNotificationListResponse(Slice<Notification> notificationPage) {
        List<NotificationResponse> notifications = notificationPage.stream()
                .map(NotificationResponseMapper::toNotificationResponse)
                .toList();
        return NotificationListResponse.of(
                notifications,
                notificationPage.getNumber() + 1,
                notificationPage.getSize(),
                notificationPage.hasNext());
    }
}
