package com.landy.batch.maintenance.infra.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;

/** 요청 만료와 사진 정리가 공유하는 상한·실패 판정을 검증한다. Job별 연결은 각 JobConfig 테스트가 맡는다. */
@ExtendWith(MockitoExtension.class)
class MaintenanceSweepTaskletTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-30T19:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDateTime SWEEP_TIME = LocalDateTime.of(2026, 10, 1, 4, 0);
    private static final String LABEL = "집수리 요청 만료";
    private static final String PROPERTY_PREFIX = "maintenance.expiry";

    @Mock
    private MaintenanceSweepTasklet.Sweep sweep;

    @Test
    void emptyPageFinishesWithoutAnExtraRead() {
        given(sweep.sweep(SWEEP_TIME, 0, 50)).willReturn(MaintenanceSweepResult.of(0, 0, 0, 0, false));
        MaintenanceSweepTasklet tasklet = tasklet(20);

        assertThat(tasklet.execute(contribution(), null)).isEqualTo(RepeatStatus.FINISHED);

        verify(sweep).sweep(SWEEP_TIME, 0, 50);
    }

    @Test
    void advancesPastFailedItemsBeforeFailingAfterTheFinalPage() {
        given(sweep.sweep(SWEEP_TIME, 0, 50)).willReturn(MaintenanceSweepResult.of(50, 50, 49, 1, true));
        given(sweep.sweep(SWEEP_TIME, 50, 50)).willReturn(MaintenanceSweepResult.of(51, 1, 1, 0, false));
        MaintenanceSweepTasklet tasklet = tasklet(20);
        StepContribution contribution = contribution();

        assertThat(tasklet.execute(contribution, null)).isEqualTo(RepeatStatus.CONTINUABLE);
        assertThatThrownBy(() -> tasklet.execute(contribution, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(LABEL + " 미완료")
                .hasMessageContaining("attempted=51", "failed=1", "remaining=false");

        assertThat(contribution.getWriteCount()).isEqualTo(50);
        verify(sweep).sweep(SWEEP_TIME, 50, 50);
    }

    @Test
    void reachingPageLimitWithRemainingItemsFailsForOperatorRetry() {
        given(sweep.sweep(SWEEP_TIME, 0, 50)).willReturn(MaintenanceSweepResult.of(50, 50, 50, 0, true));
        MaintenanceSweepTasklet tasklet = tasklet(1);

        assertThatThrownBy(() -> tasklet.execute(contribution(), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("processedPages=1", "remaining=true");
    }

    @Test
    void exactLimitWithoutRemainingItemsCompletes() {
        given(sweep.sweep(SWEEP_TIME, 0, 50)).willReturn(MaintenanceSweepResult.of(50, 50, 50, 0, false));

        assertThat(tasklet(1).execute(contribution(), null)).isEqualTo(RepeatStatus.FINISHED);
    }

    @Test
    void capturesOneCutoffForAllPagesInsteadOfMovingItWithTheClock() {
        Clock advancingClock = mock(Clock.class);
        given(advancingClock.getZone()).willReturn(CLOCK.getZone());
        given(advancingClock.instant())
                .willReturn(CLOCK.instant(), CLOCK.instant().plusSeconds(3600));
        given(sweep.sweep(SWEEP_TIME, 0, 50)).willReturn(MaintenanceSweepResult.of(50, 50, 50, 0, true));
        given(sweep.sweep(SWEEP_TIME, 50, 50)).willReturn(MaintenanceSweepResult.of(51, 1, 1, 0, false));
        MaintenanceSweepTasklet tasklet =
                new MaintenanceSweepTasklet(sweep, LABEL, PROPERTY_PREFIX, advancingClock, 50, 20);

        tasklet.execute(contribution(), null);
        tasklet.execute(contribution(), null);

        verify(advancingClock, times(1)).instant();
        verify(sweep).sweep(SWEEP_TIME, 50, 50);
    }

    @Test
    void candidateQueryFailureStopsTheExecution() {
        IllegalStateException failure = new IllegalStateException("query unavailable");
        given(sweep.sweep(SWEEP_TIME, 0, 50)).willThrow(failure);
        MaintenanceSweepTasklet tasklet = tasklet(20);

        assertThatThrownBy(() -> tasklet.execute(contribution(), null)).isSameAs(failure);
    }

    @Test
    void rejectsNonPositiveLimitsBeforeAnyWork() {
        assertThatThrownBy(() -> new MaintenanceSweepTasklet(sweep, LABEL, PROPERTY_PREFIX, CLOCK, 0, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(PROPERTY_PREFIX + ".page-size");
        assertThatThrownBy(
                        () -> new MaintenanceSweepTasklet(sweep, LABEL, PROPERTY_PREFIX, CLOCK, Integer.MAX_VALUE, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MaintenanceSweepTasklet(sweep, LABEL, PROPERTY_PREFIX, CLOCK, 50, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(PROPERTY_PREFIX + ".max-pages-per-run");
        verifyNoInteractions(sweep);
    }

    private MaintenanceSweepTasklet tasklet(int maxPages) {
        return new MaintenanceSweepTasklet(sweep, LABEL, PROPERTY_PREFIX, CLOCK, 50, maxPages);
    }

    private StepContribution contribution() {
        JobInstance instance = new JobInstance(1L, "maintenanceSweepJob");
        JobExecution execution = new JobExecution(1L, instance, new JobParameters());
        StepExecution stepExecution = new StepExecution(1L, "maintenanceSweepStep", execution);
        return new StepContribution(stepExecution);
    }
}
