package com.landy.core.notification.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.NotificationOutboxEventFixture;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.support.CoreJpaTest;

@CoreJpaTest
@Transactional
class NotificationOutboxEventRepositoryTest {

    @Autowired
    private NotificationOutboxEventRepository notificationOutboxRepository;

    @Test
    void findAllReadyToDispatchReturnsPendingAndRetryableFailedOnly() {
        LocalDateTime retryBefore = LocalDateTime.of(2026, 5, 5, 8, 50);
        NotificationOutboxEvent pending = outbox(100L);
        NotificationOutboxEvent retryableFailed = failedOutbox(101L, retryBefore.minusSeconds(1), 1);
        NotificationOutboxEvent recentFailed = failedOutbox(102L, retryBefore.plusSeconds(1), 1);
        NotificationOutboxEvent exhaustedFailed = failedOutbox(103L, retryBefore.minusSeconds(1), 7);
        NotificationOutboxEvent sent = outbox(104L);
        sent.markSent(retryBefore.minusMinutes(1));
        NotificationOutboxEvent skipped = outbox(105L);
        skipped.markSkipped(retryBefore.minusMinutes(1), "발송 생략");
        // 발송 도중 크래시로 방치된 SENDING은 지연 시간이 지나면 회수, 방금 선점된 SENDING은 제외
        NotificationOutboxEvent staleSending = outbox(106L);
        staleSending.markSending(retryBefore.minusSeconds(1));
        NotificationOutboxEvent freshSending = outbox(107L);
        freshSending.markSending(retryBefore.plusSeconds(1));
        notificationOutboxRepository.saveAll(List.of(
                pending, retryableFailed, recentFailed, exhaustedFailed, sent, skipped, staleSending, freshSending));

        List<NotificationOutboxEvent> readyOutboxes =
                notificationOutboxRepository.findAllReadyToDispatch(7, retryBefore, PageRequest.of(0, 10));

        assertThat(readyOutboxes)
                .extracting(NotificationOutboxEvent::getNotificationId)
                .containsExactlyInAnyOrder(100L, 101L, 106L);
    }

    private NotificationOutboxEvent failedOutbox(Long notificationId, LocalDateTime failedAt, int attempts) {
        NotificationOutboxEvent outbox = outbox(notificationId);
        for (int attempt = 0; attempt < attempts; attempt++) {
            outbox.markFailed(failedAt, "INTERNAL", "Internal server error.");
        }
        return outbox;
    }

    private NotificationOutboxEvent outbox(Long notificationId) {
        return NotificationOutboxEventFixture.builder()
                .notificationId(notificationId)
                .userId(1L)
                .fcmTokenId(notificationId + 1000L)
                .tokenValue("token-" + notificationId)
                .build();
    }
}
