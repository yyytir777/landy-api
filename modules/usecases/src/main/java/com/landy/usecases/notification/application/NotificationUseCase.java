package com.landy.usecases.notification.application;

import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.NotificationResponse;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;
import com.landy.usecases.notification.application.dto.UnreadNotificationCountResponse;

/** 본인 알림함의 목록·상세·미읽음 수 조회와 읽음·삭제 처리를 제공하는 공개 계약이다. */
public interface NotificationUseCase {

    /** 사용자 알림함의 한 페이지를 읽어 목록 응답으로 조립한다. 조회와 응답 변환을 읽기 전용 트랜잭션 안에서 마친다. */
    NotificationListResponse getNotifications(Long userId, PageQuery pageQuery);

    /** 본인 소유임이 확인된 알림만 상세 응답으로 반환해 다른 사용자의 알림 내용이 노출되지 않게 한다. */
    NotificationResponse getNotification(Long userId, Long notificationId);

    /** 삭제되지 않은 미읽음 알림 수를 응답으로 감싸 앱의 알림 배지에 제공한다. */
    UnreadNotificationCountResponse getUnreadNotificationCount(Long userId);

    /** 알림 소유권을 확인한 뒤 읽음 상태를 변경해 타인의 알림 조작을 막는다. */
    void markNotificationAsRead(Long userId, Long notificationId);

    /** 요청한 알림 전체의 존재·소유권을 먼저 확인한 뒤 함께 읽음 처리해 검증 도중 일부만 변경되는 일을 막는다. */
    void markNotificationsAsRead(Long userId, ReadNotificationsCommand command);

    /** 소유권이 확인된 알림을 soft delete하여 알림함에서는 숨기고 저장 이력은 남긴다. */
    void deleteNotification(Long userId, Long notificationId);
}
