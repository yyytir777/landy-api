package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 계약서 상태 수렴과 release gate를 Prometheus에서 확인하기 위한 PII 없는 지표 집계기다.
 * 이전 worker callback·시간 초과 지표는 contract-ocr가 집계한다.
 *
 * <p>storage 적체 gauge는 상태를 보관하지 않고 조회(scrape) 시점마다 미완료 파일 작업을 DB에서 읽는다. 같은 outbox를 사용자 경로뿐
 * 아니라 관리자 대행 탈퇴·관리자 재시도·이전 worker 회수(contract-ocr)도 처리하므로, 회수 라운드 끝에 기억해 둔 값을 노출하면 다른
 * 실행 경로가 처리한 행이 다음 사용자 경로 회수 전까지 반영되지 않는다.
 *
 * <p>Micrometer는 gauge 함수를 scrape 안에서 동기로 평가한다. scrape 스레드가 직접 DB를 읽으면 연결 풀 고갈·DB 장애 때 Hikari 연결
 * 대기(기본 30초)가 Prometheus scrape 제한 시간(10초)을 넘겨, 장애 진단에 필요한 hikari·http 지표까지 담긴 응답 전체가 사라진다. 그래서
 * 조회는 전용 스레드 하나가 하고 scrape는 gauge마다 {@link #STORAGE_READ_BUDGET}까지만 기다린다. 그 안에 끝나지 않거나 조회가 실패하면
 * 값을 알 수 없음(NaN)으로 둔다. gauge마다 진행 중인 조회는 하나뿐이라 DB가 멈춘 동안 scrape가 반복돼도 연결 풀 대기자를 늘리지 않는다.
 */
@Slf4j
@Component
public class ContractMetrics {

    static final String STORAGE_BACKLOG = "contract.ocr.storage.outbox.backlog";
    static final String STORAGE_OLDEST_AGE = "contract.ocr.storage.outbox.oldest.age.seconds";

    /** scrape 한 번이 적체 gauge 하나의 DB 조회를 기다리는 최대 시간이다. 두 gauge를 합쳐도 scrape 제한 시간(10초)보다 짧다. */
    static final Duration STORAGE_READ_BUDGET = Duration.ofSeconds(2);

    private final MeterRegistry registry;
    private final ContractStorageOutboxRepository contractStorageOutboxRepository;
    private final Clock clock;
    private final Duration storageReadBudget;
    private final ExecutorService storageReader = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("contract-storage-gauge-", 0).daemon().factory());
    private final InFlightRead storageBacklogRead = new InFlightRead();
    private final InFlightRead storageOldestAgeRead = new InFlightRead();

    @Autowired
    public ContractMetrics(
            MeterRegistry registry, ContractStorageOutboxRepository contractStorageOutboxRepository, Clock clock) {
        this(registry, contractStorageOutboxRepository, clock, STORAGE_READ_BUDGET);
    }

    /** 제한 시간을 줄여 DB가 응답하지 않는 경우를 빠르게 검증하는 테스트용 생성자다. */
    ContractMetrics(
            MeterRegistry registry,
            ContractStorageOutboxRepository contractStorageOutboxRepository,
            Clock clock,
            Duration storageReadBudget) {
        this.registry = registry;
        this.contractStorageOutboxRepository = contractStorageOutboxRepository;
        this.clock = clock;
        this.storageReadBudget = storageReadBudget;
        // gauge는 기본으로 상태 객체를 약하게 참조해, 등록한 객체를 따로 붙잡지 않으면 GC 뒤 값이 NaN이 된다. 이 객체가 상태이므로
        // registry가 강하게 붙잡게 한다(빈과 registry의 수명이 같아 누수가 아니다).
        Gauge.builder(STORAGE_BACKLOG, this, ContractMetrics::storageBacklog)
                .strongReference(true)
                .register(registry);
        Gauge.builder(STORAGE_OLDEST_AGE, this, ContractMetrics::storageOldestAgeSeconds)
                .strongReference(true)
                .register(registry);
    }

    /** 동일 요청 재생 횟수를 기록해 재시도 처리 현황을 확인할 수 있게 한다. */
    public void recordIdempotencyReplay() {
        registry.counter("contract.ocr.idempotency", "result", "replay").increment();
    }

    /** 같은 키에 다른 요청 내용이 들어온 충돌 횟수를 기록한다. */
    public void recordIdempotencyConflict() {
        registry.counter("contract.ocr.idempotency", "result", "conflict").increment();
    }

    /** 접수 거절을 업무 오류 코드별로 구분해 운영 중단과 정원 부족을 식별한다. */
    public void recordAdmissionRejection(ErrorCode errorCode) {
        registry.counter("contract.ocr.admission", "result", "rejected", "reason", errorCode.name())
                .increment();
    }

    /** 미완료(PENDING·PROCESSING·FAILED) 파일 작업 수다. */
    double storageBacklog() {
        return readWithinBudget(
                storageBacklogRead, () -> (double) contractStorageOutboxRepository.countBacklog(), "backlog");
    }

    /**
     * 가장 오래된 미완료 작업의 관측 시점 대기 시간(초)이다. 회수가 멈춰 있어도 조회할 때마다 늘어나야 실패 경보가 발동한다. 대상이
     * 없거나 시각이 미래이면 0이다.
     */
    double storageOldestAgeSeconds() {
        return readWithinBudget(
                storageOldestAgeRead,
                () -> (double) ageSeconds(contractStorageOutboxRepository.findOldestBacklogCreatedAt()),
                "backlog 대기 시간");
    }

    /** 컨텍스트 종료 시 진행 중인 조회를 중단하고 조회 스레드를 정리한다. */
    @PreDestroy
    void close() {
        storageReader.shutdownNow();
    }

    /**
     * 조회를 전용 스레드에 맡기고 결과를 제한 시간만 기다린다. 앞선 조회가 아직 끝나지 않았으면 새로 제출하지 않고 그 결과를 기다려,
     * 끝난 뒤의 관측은 항상 새로 조회한 값을 쓴다.
     */
    private double readWithinBudget(InFlightRead inFlightRead, Callable<Double> query, String metric) {
        try {
            return inFlightRead
                    .currentOrSubmit(storageReader, query)
                    .get(storageReadBudget.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            log.warn("[ContractStorage] {} 지표 조회 시간 초과: budgetMillis={}", metric, storageReadBudget.toMillis());
        } catch (ExecutionException exception) {
            log.warn(
                    "[ContractStorage] {} 지표 조회 실패: errorType={}",
                    metric,
                    exception.getCause().getClass().getSimpleName());
        } catch (RejectedExecutionException exception) {
            log.warn("[ContractStorage] {} 지표 조회 실패: errorType={}", metric, "RejectedExecutionException");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        return Double.NaN;
    }

    /** 감사 시각을 애플리케이션 Clock의 시간대로 해석해 관측 시점의 대기 시간을 계산한다. */
    private long ageSeconds(LocalDateTime createdAt) {
        if (createdAt == null) {
            return 0L;
        }
        // 입력은 감사 컬럼(created_at)이므로 Clock zone(Asia/Seoul) 벽시계로 해석한다.
        // UTC로 읽으면 age가 음수→0으로 클램프되어 9시간 미만 백로그가 관측되지 않는다.
        Instant created = createdAt.atZone(clock.getZone()).toInstant();
        return Math.max(0L, Duration.between(created, clock.instant()).toSeconds());
    }

    /** gauge 하나에서 진행 중인 DB 조회다. 동시에 들어온 scrape도 같은 조회를 기다린다. */
    private static final class InFlightRead {

        private Future<Double> current;

        synchronized Future<Double> currentOrSubmit(ExecutorService executor, Callable<Double> query) {
            if (current == null || current.isDone()) {
                current = executor.submit(query);
            }
            return current;
        }
    }
}
