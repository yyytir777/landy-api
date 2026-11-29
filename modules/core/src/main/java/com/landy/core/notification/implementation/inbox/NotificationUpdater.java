package com.landy.core.notification.implementation.inbox;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.domain.entity.Notification;

@Component
@RequiredArgsConstructor
public class NotificationUpdater {

    private final Clock clock;

    /** 소유권 확인이 끝난 알림을 읽음 상태로 전환한다. 존재·권한 검증은 선행 조회가 담당한다. */
    public void markRead(Notification notification) {
        notification.markRead();
    }

    /** 검증이 끝난 선택 목록을 함께 읽음 처리한다. 전체 대상 검증 후 변경하는 서비스 흐름에서 사용한다. */
    public void markRead(List<Notification> notifications) {
        notifications.forEach(Notification::markRead);
    }

    /** 알림 이력을 보존하면서 사용자 목록에서 숨기도록 현재 시각으로 soft delete한다. */
    public void delete(Notification notification) {
        notification.markDeleted(LocalDateTime.now(clock));
    }
}
