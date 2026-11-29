package com.landy.core.notification.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.fixture.NotificationFixture;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.NotificationResponse;

class NotificationResponseMapperTest {

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void publicTypeAndReadPropertyKeepTheirJsonNames(NotificationType type) {
        Notification notification = NotificationFixture.builder()
                .notificationId(7L)
                .type(type)
                .daysAfterDueDate(12)
                .isRead(true)
                .build();

        NotificationResponse response = NotificationResponseMapper.toNotificationResponse(notification);
        JsonNode json = JsonMapper.builder().build().valueToTree(response);

        assertThat(json.get("type").asString()).isEqualTo(type.name());
        assertThat(json.get("isRead").asBoolean()).isTrue();
        assertThat(json.has("read")).isFalse();
        assertThat(response.daysAfterDueDate()).isEqualTo(12);
    }

    @Test
    void listKeepsLegacyOverdueDefaultsAndSliceMetadata() {
        Notification notification = NotificationFixture.builder()
                .notificationId(8L)
                .type(NotificationType.OVERDUE)
                .daysAfterDueDate(null)
                .build();
        SliceImpl<Notification> page = new SliceImpl<>(List.of(notification), PageRequest.of(2, 10), true);

        NotificationListResponse response = NotificationResponseMapper.toNotificationListResponse(page);

        assertThat(response.page()).isEqualTo(3);
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.hasNext()).isTrue();
        assertThat(response.items().getFirst().notificationId()).isEqualTo(8L);
        assertThat(response.items().getFirst().daysAfterDueDate()).isEqualTo(1);
    }
}
