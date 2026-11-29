package com.landy.core.notification.implementation.inbox;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.infra.persistence.NotificationRepository;

@Component
@RequiredArgsConstructor
public class NotificationAppender {

    private final NotificationRepository repository;

    /** 업무별로 내용이 확정된 알림을 저장하고 outbox 연결에 사용할 식별자가 포함된 결과를 반환한다. */
    public Notification append(Notification notification) {
        return repository.save(notification);
    }
}
