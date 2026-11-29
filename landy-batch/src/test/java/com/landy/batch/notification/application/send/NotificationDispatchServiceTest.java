package com.landy.batch.notification.application.send;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.core.notification.application.dto.DispatchClaim;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.DispatchSummary;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;
import com.landy.core.notification.implementation.send.PushGateway;

class NotificationDispatchServiceTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 5, 5, 9, 0);
    private static final Clock CLOCK = Clock.fixed(Instant.from(NOW.atZone(ZONE_ID)), ZONE_ID);

    @Test
    void dispatchReadyUntilDrainedContinuesWhileThePageIsFull() {
        NotificationOutboxRecorder recorder = mock(NotificationOutboxRecorder.class);
        given(recorder.claimReady(2, NOW))
                .willReturn(
                        new DispatchClaim(2, List.of(), new DispatchResult(1, 1, 0, 0)),
                        new DispatchClaim(2, List.of(), new DispatchResult(2, 0, 0, 0)),
                        new DispatchClaim(1, List.of(), new DispatchResult(0, 0, 1, 0)));
        NotificationDispatchService dispatchService = new NotificationDispatchService(
                new NotificationOutboxDispatcher(recorder, mock(PushGateway.class), CLOCK));

        DispatchSummary summary = dispatchService.dispatchReadyUntilDrained(2);

        assertThat(summary.processedCount()).isEqualTo(5);
        assertThat(summary.result()).isEqualTo(new DispatchResult(3, 1, 1, 0));
        verify(recorder, times(3)).claimReady(2, NOW);
    }
}
