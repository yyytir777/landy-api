package com.landy.batch.global.infra.batch.operations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.landy.batch.global.infra.batch.persistence.BatchExecutionStatusRepository;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerScheduler;

@ExtendWith(MockitoExtension.class)
@DisplayName("Batch 실행 여부 엔드포인트")
class BatchActivityEndpointTest {

    private static final Duration RUNNING_WARNING_AGE = Duration.ofMinutes(10);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-19T00:20:00Z"), ZoneId.of("Asia/Seoul"));

    @Mock
    private ThreadPoolTaskExecutor batchTaskExecutor;

    @Mock
    private BatchExecutionStatusRepository executionStatusRepository;

    @Mock
    private BatchTriggerScheduler triggerScheduler;

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    @DisplayName("실행 갱신 허용 시간이 0 또는 음수면 잘못된 설정으로 시작을 거절한다")
    void rejectsNonPositiveRunningWarningAge(long seconds) {
        assertThatThrownBy(() -> new BatchActivityEndpoint(
                        batchTaskExecutor,
                        executionStatusRepository,
                        triggerScheduler,
                        CLOCK,
                        Duration.ofSeconds(seconds)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("batch.operations.running-warning-age");
    }

    @Test
    @DisplayName("아무 인스턴스도 돌리고 있지 않으면 교체해도 된다고 답한다")
    void reportsIdleWhenNothingIsRunningAnywhere() {
        given(batchTaskExecutor.getActiveCount()).willReturn(0);
        given(executionStatusRepository.hasActiveExecutionSince(any())).willReturn(false);

        assertThat(endpoint().batchActivity()).containsEntry("running", false);
    }

    @Test
    @DisplayName("이 JVM이 돌리는 중이면 메타데이터를 보지 않고 실행 중이라고 답한다")
    void reportsRunningFromLocalWorkerWithoutQuerying() {
        given(batchTaskExecutor.getActiveCount()).willReturn(1);

        assertThat(endpoint().batchActivity()).containsEntry("running", true);

        verifyNoInteractions(executionStatusRepository);
    }

    /** 인스턴스가 여럿이면 ALB가 다른 인스턴스로 보낼 수 있다. 자기 JVM만 보면 옆에서 도는 Job을 놓친다. */
    @Test
    @DisplayName("다른 인스턴스가 돌리는 중이면 실행 중이라고 답한다")
    void reportsRunningWhenAnotherInstanceIsRunning() {
        given(batchTaskExecutor.getActiveCount()).willReturn(0);
        given(executionStatusRepository.hasActiveExecutionSince(any())).willReturn(true);

        assertThat(endpoint().batchActivity()).containsEntry("running", true);
    }

    @Test
    @DisplayName("stale 판정 기준만큼 지난 실행은 조회에서 제외한다")
    void asksOnlyForExecutionsUpdatedWithinTheStaleThreshold() {
        given(batchTaskExecutor.getActiveCount()).willReturn(0);
        given(executionStatusRepository.hasActiveExecutionSince(any())).willReturn(false);

        endpoint().batchActivity();

        ArgumentCaptor<LocalDateTime> threshold = ArgumentCaptor.forClass(LocalDateTime.class);
        org.mockito.Mockito.verify(executionStatusRepository).hasActiveExecutionSince(threshold.capture());
        assertThat(threshold.getValue())
                .isEqualTo(LocalDateTime.now(CLOCK.withZone(ZoneId.systemDefault()))
                        .minus(RUNNING_WARNING_AGE));
    }

    @Test
    @DisplayName("메타데이터 조회가 실패하면 이 인스턴스 상태만으로 답한다")
    void fallsBackToLocalStateWhenTheQueryFails() {
        given(batchTaskExecutor.getActiveCount()).willReturn(0);
        lenient()
                .when(executionStatusRepository.hasActiveExecutionSince(any()))
                .thenThrow(new QueryTimeoutException("배포를 세우는 쪽이 더 위험하다"));

        assertThat(endpoint().batchActivity()).containsEntry("running", false);
    }

    @Test
    @DisplayName("DB에서 바꾼 실제 예약이 발화 직전 또는 직후면 실행 중인 Job이 없어도 배포를 기다리게 한다")
    void reportsUpcomingDynamicTrigger() {
        given(triggerScheduler.hasExecutionBetween(
                        CLOCK.instant().minus(Duration.ofMinutes(2)),
                        CLOCK.instant().plus(Duration.ofMinutes(10))))
                .willReturn(true);

        assertThat(endpoint().batchActivity()).containsEntry("running", false).containsEntry("startingSoon", true);
    }

    private BatchActivityEndpoint endpoint() {
        return new BatchActivityEndpoint(
                batchTaskExecutor, executionStatusRepository, triggerScheduler, CLOCK, RUNNING_WARNING_AGE);
    }
}
