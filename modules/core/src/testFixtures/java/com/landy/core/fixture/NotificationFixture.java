package com.landy.core.fixture;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;

public final class NotificationFixture {

    private NotificationFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long notificationId;
        private Long userId = 1L;
        private Long tenantId = 10L;
        private String title = "납부일 알림";
        private String content = "홍길동님의 납부일입니다.";
        private NotificationType type = NotificationType.DUE;
        private LocalDate targetDate = LocalDate.of(2026, 6, 5);
        private Integer daysAfterDueDate;
        private LocalDateTime sentAt = LocalDateTime.of(2026, 6, 5, 9, 0);
        private Boolean isRead = false;
        private LocalDateTime createdAt;

        private Builder() {}

        public Builder notificationId(Long notificationId) {
            this.notificationId = notificationId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder tenantId(Long tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder content(String content) {
            this.content = content;
            return this;
        }

        public Builder type(NotificationType type) {
            this.type = type;
            return this;
        }

        public Builder targetDate(LocalDate targetDate) {
            this.targetDate = targetDate;
            return this;
        }

        public Builder daysAfterDueDate(Integer daysAfterDueDate) {
            this.daysAfterDueDate = daysAfterDueDate;
            return this;
        }

        public Builder sentAt(LocalDateTime sentAt) {
            this.sentAt = sentAt;
            return this;
        }

        public Builder isRead(Boolean isRead) {
            this.isRead = isRead;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Notification build() {
            Notification notification = Notification.builder()
                    .userId(userId)
                    .tenantId(tenantId)
                    .title(title)
                    .content(content)
                    .type(type)
                    .targetDate(targetDate)
                    .daysAfterDueDate(daysAfterDueDate)
                    .sentAt(sentAt)
                    .build();
            FixtureReflectionSupport.setField(notification, "notificationId", notificationId);
            FixtureReflectionSupport.setField(notification, "isRead", isRead);
            FixtureReflectionSupport.setBaseFields(notification, createdAt, null, null);
            return notification;
        }
    }
}
