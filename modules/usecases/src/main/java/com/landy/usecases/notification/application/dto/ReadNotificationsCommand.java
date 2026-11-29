package com.landy.usecases.notification.application.dto;

import java.util.List;

public record ReadNotificationsCommand(List<Long> notificationIds) {

    /** 본문 생략과 ids=null은 전체 읽음이라는 기존 API 의미를 유지한다. */
    public static ReadNotificationsCommand all() {
        return new ReadNotificationsCommand(null);
    }
}
