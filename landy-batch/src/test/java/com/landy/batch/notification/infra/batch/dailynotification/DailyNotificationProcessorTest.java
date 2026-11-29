package com.landy.batch.notification.infra.batch.dailynotification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.implementation.policy.BillingNotificationDecision;
import com.landy.core.notification.domain.type.NotificationType;

@ExtendWith(MockitoExtension.class)
class DailyNotificationProcessorTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 10);

    @Mock
    private DailyNotificationGenerator notificationGenerator;

    @Test
    void turnsUnexpectedPreparationFailuresIntoAFailedItem() {
        given(notificationGenerator.prepareForUser(1L, TARGET_DATE))
                .willThrow(new NullPointerException("unexpected calculation failure"));

        // Batch skip 대신 결과 객체로 내려보내 writer가 실패 사용자로 집계한다.
        assertThat(processor().process(1L)).isEqualTo(PreparedDailyNotificationUser.failed(1L, TARGET_DATE));
    }

    @Test
    void filtersOnlyUsersWithoutNewNotificationsAndKeepsFailuresAndNotificationsVisible() {
        given(notificationGenerator.prepareForUser(1L, TARGET_DATE))
                .willReturn(new PreparedDailyNotificationUser(1L, TARGET_DATE, Map.of(), false));
        given(notificationGenerator.prepareForUser(2L, TARGET_DATE))
                .willReturn(PreparedDailyNotificationUser.failed(2L, TARGET_DATE));
        PreparedDailyNotificationUser withNotification = new PreparedDailyNotificationUser(
                3L,
                TARGET_DATE,
                Map.of(
                        3L,
                        List.of(new BillingNotificationDecision(
                                NotificationType.DUE, TARGET_DATE, 0, "납부일", "납부일 알림"))),
                false);
        given(notificationGenerator.prepareForUser(3L, TARGET_DATE)).willReturn(withNotification);

        assertThat(processor().process(1L)).isNull();
        assertThat(processor().process(2L).preparationFailed()).isTrue();
        assertThat(processor().process(3L)).isSameAs(withNotification);
    }

    private DailyNotificationProcessor processor() {
        return new DailyNotificationProcessor(notificationGenerator, TARGET_DATE);
    }
}
