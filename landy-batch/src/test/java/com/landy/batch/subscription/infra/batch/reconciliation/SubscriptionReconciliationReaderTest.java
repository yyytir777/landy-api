package com.landy.batch.subscription.infra.batch.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.batch.subscription.application.SubscriptionReconciliationService;

class SubscriptionReconciliationReaderTest {

    @Test
    void stopsAtRuntimeBudgetAndNextExecutionSelectsCurrentCandidatesAgain() {
        SubscriptionReconciliationService service = mock(SubscriptionReconciliationService.class);
        Clock clock = mock(Clock.class);
        Instant now = Instant.parse("2026-10-06T00:00:00Z");
        given(service.findCandidates(now, 4)).willReturn(List.of(1L, 2L, 3L, 4L));
        given(clock.instant()).willReturn(now, now, now.plusSeconds(120), now, now);
        SubscriptionReconciliationReader reader =
                new SubscriptionReconciliationReader(service, clock, 4, Duration.ofMinutes(2));

        assertThat(reader.read()).isEqualTo(1L);
        assertThat(reader.read()).isNull();
        SubscriptionReconciliationReader nextExecution =
                new SubscriptionReconciliationReader(service, clock, 4, Duration.ofMinutes(2));
        assertThat(nextExecution.read()).isEqualTo(1L);
        verify(service, times(2)).findCandidates(now, 4);
    }
}
