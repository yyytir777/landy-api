package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;

/**
 * 관리자 단독 실행에서 등록하는 storage 적체 gauge가 DB 조회를 scrape 스레드에서 제한 시간까지만 기다리는지, 등록한 객체를 따로
 * 붙잡지 않아도 값을 잃지 않는지 확인한다. 연결 풀이 고갈되면 조회가 Hikari 연결 대기 시간만큼 멈추는데, gauge가 그만큼 scrape를
 * 붙잡으면 Prometheus 응답 전체가 제한 시간을 넘겨 사라진다.
 */
class ContractOcrMetricsGaugeReadTest {

    private static final Duration BUDGET = Duration.ofMillis(100);
    /** 제한 시간을 지켰는지 판단하는 상한이다. CI 지연을 감안해 넉넉히 두되 Hikari 연결 대기(30초)와는 확실히 구분된다. */
    private static final Duration SCRAPE_UPPER_BOUND = Duration.ofSeconds(2);

    private final ContractOcrStorageOutboxRepository outbox = mock(ContractOcrStorageOutboxRepository.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final CountDownLatch queryStarted = new CountDownLatch(1);
    private final CountDownLatch databaseResponds = new CountDownLatch(1);
    private final ContractOcrMetrics metrics = new ContractOcrMetrics(registry, outbox, Clock.systemUTC(), BUDGET);

    @AfterEach
    void releaseDatabase() {
        databaseResponds.countDown();
        metrics.destroy();
    }

    @Test
    @DisplayName("DB가 응답하지 않으면 scrape를 제한 시간 이상 붙잡지 않고 값을 알 수 없음(NaN)으로 둔다")
    void unansweredDatabaseDoesNotStallTheScrape() {
        given(outbox.countBacklog()).willAnswer(invocation -> blockUntilTheDatabaseResponds(3L));
        metrics.afterSingletonsInstantiated();

        long startedAt = System.nanoTime();
        double backlog =
                registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value();
        double oldestAge =
                registry.get(ContractOcrMetrics.STORAGE_OLDEST_AGE).gauge().value();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        assertThat(backlog).isNaN();
        assertThat(oldestAge).isNaN();
        assertThat(elapsed).isLessThan(SCRAPE_UPPER_BOUND);
    }

    @Test
    @DisplayName("앞선 조회가 끝나지 않았으면 scrape가 반복돼도 새 조회를 내지 않고, DB가 회복하면 다음 관측은 실제 값이다")
    void repeatedScrapesWaitOnTheSameUnfinishedQuery() throws InterruptedException {
        given(outbox.countBacklog()).willAnswer(invocation -> blockUntilTheDatabaseResponds(3L));
        metrics.afterSingletonsInstantiated();

        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isNaN();
        assertThat(queryStarted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isNaN();
        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isNaN();
        verify(outbox, times(1)).countBacklog();

        databaseResponds.countDown();

        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isEqualTo(3.0);
        verify(outbox, atMost(2)).countBacklog();
    }

    @Test
    @DisplayName("컨텍스트가 닫힌 뒤의 관측은 DB를 조회하지 않고 값을 알 수 없음(NaN)으로 둔다")
    void destroyedMetricsDoNotQueryTheDatabase() {
        metrics.afterSingletonsInstantiated();
        metrics.destroy();

        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isNaN();
        verifyNoInteractions(outbox);
    }

    @Test
    @DisplayName("등록한 객체를 따로 붙잡지 않아도 GC 뒤에 gauge가 값을 잃지 않는다")
    void gaugeKeepsItsStateWithoutAnOutsideReference() throws InterruptedException {
        SimpleMeterRegistry unreferencedRegistry = new SimpleMeterRegistry();
        ContractOcrStorageOutboxRepository unreferencedOutbox = mock(ContractOcrStorageOutboxRepository.class);
        given(unreferencedOutbox.countBacklog()).willReturn(3L);
        registerWithoutKeepingAReference(unreferencedRegistry, unreferencedOutbox);

        for (int attempt = 0; attempt < 5; attempt++) {
            System.gc();
            Thread.sleep(20);
        }

        assertThat(unreferencedRegistry
                        .get(ContractOcrMetrics.STORAGE_BACKLOG)
                        .gauge()
                        .value())
                .isEqualTo(3.0);
    }

    private <T> T blockUntilTheDatabaseResponds(T value) throws InterruptedException {
        queryStarted.countDown();
        databaseResponds.await();
        return value;
    }

    private static void registerWithoutKeepingAReference(
            SimpleMeterRegistry registry, ContractOcrStorageOutboxRepository outbox) {
        new ContractOcrMetrics(registry, outbox, Clock.systemUTC(), BUDGET).afterSingletonsInstantiated();
    }
}
