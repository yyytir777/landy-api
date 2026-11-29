package com.landy.admin.fixture;

import java.time.LocalDateTime;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;

/** 관리자는 outbox 행을 만들지 않으므로 생성 API가 없다. 단위 테스트용 행만 반사로 채운다. */
public final class AdminNotificationOutboxFixture {

    private AdminNotificationOutboxFixture() {}

    /** 한 번 시도한 뒤 오류가 남은 상태의 outbox를 만든다. */
    public static AdminNotificationOutbox attempted(AdminNotificationDeliveryStatus status) {
        AdminNotificationOutbox outbox = BeanUtils.instantiateClass(AdminNotificationOutbox.class);
        ReflectionTestUtils.setField(outbox, "notificationOutboxEventId", 1L);
        ReflectionTestUtils.setField(outbox, "notificationId", 100L);
        ReflectionTestUtils.setField(outbox, "userId", 1L);
        ReflectionTestUtils.setField(outbox, "fcmTokenId", 201L);
        ReflectionTestUtils.setField(outbox, "tokenValue", "token-1");
        ReflectionTestUtils.setField(outbox, "status", status);
        ReflectionTestUtils.setField(outbox, "attempts", 2);
        ReflectionTestUtils.setField(outbox, "lastAttemptedAt", LocalDateTime.of(2026, 9, 1, 9, 0));
        ReflectionTestUtils.setField(outbox, "lastErrorCode", "INTERNAL");
        ReflectionTestUtils.setField(outbox, "lastErrorMessage", "Internal server error.");
        return outbox;
    }
}
