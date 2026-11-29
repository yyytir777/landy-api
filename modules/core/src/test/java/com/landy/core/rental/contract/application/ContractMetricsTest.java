package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.core.rental.contract.implementation.ContractMetrics;
import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;

class ContractMetricsTest {

    private static final String BACKLOG = "contract.ocr.storage.outbox.backlog";
    private static final String OLDEST_AGE = "contract.ocr.storage.outbox.oldest.age.seconds";

    private final ContractStorageOutboxRepository outbox = mock(ContractStorageOutboxRepository.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    @DisplayName("등록만으로는 DB를 조회하지 않고 관측 시점마다 미완료 파일 작업을 읽는다")
    void readsTheBacklogOnlyWhenObserved() {
        new ContractMetrics(registry, outbox, Clock.systemUTC());

        verifyNoInteractions(outbox);
        given(outbox.countBacklog()).willReturn(3L);
        assertThat(registry.get(BACKLOG).gauge().value()).isEqualTo(3);
    }

    @Test
    @DisplayName("다른 실행 경로가 처리한 행도 다음 관측에 바로 반영된다")
    void reflectsRowsProcessedOutsideTheUserPathRecovery() {
        Clock clock = Clock.fixed(Instant.parse("2026-09-29T00:16:00Z"), ZoneId.of("Asia/Seoul"));
        new ContractMetrics(registry, outbox, clock);
        given(outbox.countBacklog()).willReturn(4L);
        given(outbox.findOldestBacklogCreatedAt()).willReturn(LocalDateTime.parse("2026-09-29T09:00:00"));
        assertThat(registry.get(BACKLOG).gauge().value()).isEqualTo(4);
        assertThat(registry.get(OLDEST_AGE).gauge().value()).isEqualTo(960);

        // 관리자 대행 탈퇴·관리자 재시도·이전 worker 회수(contract-ocr)가 같은 outbox를 처리해 적체가 사라졌다.
        given(outbox.countBacklog()).willReturn(0L);
        given(outbox.findOldestBacklogCreatedAt()).willReturn(null);
        assertThat(registry.get(BACKLOG).gauge().value()).isZero();
        assertThat(registry.get(OLDEST_AGE).gauge().value()).isZero();
    }

    @Test
    @DisplayName("파일 작업 재실행 없이도 관측 시점에 backlog 대기 시간이 증가한다")
    void ageContinuesToAdvanceWithoutDispatchingAgain() {
        Clock clock = mock(Clock.class);
        given(clock.getZone()).willReturn(ZoneId.of("Asia/Seoul"));
        given(clock.instant()).willReturn(Instant.parse("2026-09-29T00:00:00Z"));
        new ContractMetrics(registry, outbox, clock);
        given(outbox.countBacklog()).willReturn(1L);
        given(outbox.findOldestBacklogCreatedAt()).willReturn(LocalDateTime.parse("2026-09-29T09:00:00"));

        assertThat(registry.get(OLDEST_AGE).gauge().value()).isZero();
        given(clock.instant()).willReturn(Instant.parse("2026-09-29T00:16:00Z"));
        assertThat(registry.get(OLDEST_AGE).gauge().value()).isEqualTo(960);
        assertThat(registry.get(BACKLOG).gauge().value()).isEqualTo(1);
    }

    @Test
    @DisplayName("미래 감사 시각은 음수 대기 시간이 아니라 0이다")
    void futureCreatedAtIsClampedToZero() {
        Clock clock = Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneId.of("Asia/Seoul"));
        new ContractMetrics(registry, outbox, clock);
        given(outbox.findOldestBacklogCreatedAt()).willReturn(LocalDateTime.parse("2026-09-29T10:00:00"));

        assertThat(registry.get(OLDEST_AGE).gauge().value()).isZero();
    }

    @Test
    @DisplayName("DB 조회에 실패하면 0으로 속이지 않고 값을 알 수 없음(NaN)으로 둔다")
    void unknownWhenTheDatabaseCannotBeRead() {
        new ContractMetrics(registry, outbox, Clock.systemUTC());
        given(outbox.countBacklog()).willThrow(new DataAccessResourceFailureException("db down"));
        given(outbox.findOldestBacklogCreatedAt()).willThrow(new DataAccessResourceFailureException("db down"));

        assertThat(registry.get(BACKLOG).gauge().value()).isNaN();
        assertThat(registry.get(OLDEST_AGE).gauge().value()).isNaN();
    }
}
