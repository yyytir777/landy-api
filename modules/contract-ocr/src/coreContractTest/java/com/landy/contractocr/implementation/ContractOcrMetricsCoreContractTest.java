package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;
import com.landy.core.rental.contract.implementation.ContractMetrics;
import com.landy.core.rental.contract.infra.persistence.ContractStorageOutboxRepository;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * contract-ocr 지표가 사용자 경로(core)와 같은 meter 이름·tag로 집계되는지, 그리고 storage 적체 gauge가 한 실행 문맥에 한 벌만
 * 남는지 대조한다.
 *
 * <p>meter 이름은 운영 대시보드·경보 계약이다. 같은 이름의 gauge를 다시 등록하면 먼저 등록된 상태 객체만 쓰이므로 contract-ocr는
 * 사용자 경로가 등록하지 않은 실행(관리자 단독)에서만 같은 이름으로 DB를 조회하는 gauge를 등록한다. 두 모듈의 gauge 모두 상태를
 * 보관하지 않고 조회 시점에 같은 outbox를 읽으므로 어느 쪽 등록이 남아도 값이 같다.
 */
class ContractOcrMetricsCoreContractTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, SEOUL);

    @Test
    @DisplayName("멱등·접수 counter는 사용자 경로와 같은 이름·tag의 한 meter로 합쳐진다")
    void countersShareTheCoreMeterIds() {
        MeterRegistry registry = new SimpleMeterRegistry();
        ContractMetrics core = new ContractMetrics(registry, mock(ContractStorageOutboxRepository.class), CLOCK);
        ContractOcrMetrics contractOcr =
                new ContractOcrMetrics(registry, mock(ContractOcrStorageOutboxRepository.class), CLOCK);

        core.recordIdempotencyReplay();
        contractOcr.recordIdempotencyReplay();
        core.recordIdempotencyConflict();
        contractOcr.recordIdempotencyConflict();
        core.recordAdmissionRejection(ErrorCode.CONTRACT_OCR_ADMISSION_CLOSED);
        contractOcr.recordAdmissionRejection(ContractOcrErrorCode.CONTRACT_OCR_ADMISSION_CLOSED);
        core.recordAdmissionRejection(ErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED);
        contractOcr.recordAdmissionRejection(ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED);

        assertThat(registry.get("contract.ocr.idempotency")
                        .tag("result", "replay")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(registry.get("contract.ocr.idempotency")
                        .tag("result", "conflict")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(registry.get("contract.ocr.admission")
                        .tags("result", "rejected", "reason", "CONTRACT_OCR_ADMISSION_CLOSED")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(registry.get("contract.ocr.admission")
                        .tags("result", "rejected", "reason", "CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED")
                        .counter()
                        .count())
                .isEqualTo(2.0);
        assertThat(registry.getMeters().stream()
                        .map(meter -> meter.getId().getName())
                        .collect(Collectors.toSet()))
                .contains("contract.ocr.idempotency", "contract.ocr.admission");
    }

    @Test
    @DisplayName("사용자 경로가 적체 gauge를 등록한 실행에서는 다시 등록하지 않아 core 값이 그대로 노출된다")
    void storageGaugesAreNotRegisteredTwice() {
        MeterRegistry registry = new SimpleMeterRegistry();
        ContractStorageOutboxRepository coreRepository = mock(ContractStorageOutboxRepository.class);
        new ContractMetrics(registry, coreRepository, CLOCK);
        ContractOcrStorageOutboxRepository repository = mock(ContractOcrStorageOutboxRepository.class);
        ContractOcrMetrics contractOcr = new ContractOcrMetrics(registry, repository, CLOCK);

        contractOcr.afterSingletonsInstantiated();
        given(coreRepository.countBacklog()).willReturn(4L);
        given(coreRepository.findOldestBacklogCreatedAt())
                .willReturn(LocalDateTime.ofInstant(NOW.minusSeconds(90), SEOUL));

        assertThat(gauges(registry)).hasSize(2);
        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isEqualTo(4.0);
        assertThat(registry.get(ContractOcrMetrics.STORAGE_OLDEST_AGE).gauge().value())
                .isEqualTo(90.0);
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("사용자 경로가 없는 실행에서는 같은 이름·tag 없는 gauge를 등록해 core와 같은 의미의 값을 DB에서 읽는다")
    void storageGaugesUseTheCoreNamesWhenCoreIsAbsent() {
        MeterRegistry coreRegistry = new SimpleMeterRegistry();
        ContractStorageOutboxRepository coreRepository = mock(ContractStorageOutboxRepository.class);
        new ContractMetrics(coreRegistry, coreRepository, CLOCK);
        given(coreRepository.countBacklog()).willReturn(4L);
        given(coreRepository.findOldestBacklogCreatedAt())
                .willReturn(LocalDateTime.ofInstant(NOW.minusSeconds(90), SEOUL));
        MeterRegistry registry = new SimpleMeterRegistry();
        ContractOcrStorageOutboxRepository repository = mock(ContractOcrStorageOutboxRepository.class);
        given(repository.countBacklog()).willReturn(4L);
        given(repository.findOldestBacklogCreatedAt()).willReturn(LocalDateTime.ofInstant(NOW.minusSeconds(90), SEOUL));

        new ContractOcrMetrics(registry, repository, CLOCK).afterSingletonsInstantiated();

        assertThat(ids(registry)).isEqualTo(ids(coreRegistry));
        assertThat(registry.get(ContractOcrMetrics.STORAGE_BACKLOG).gauge().value())
                .isEqualTo(coreRegistry
                        .get(ContractOcrMetrics.STORAGE_BACKLOG)
                        .gauge()
                        .value());
        assertThat(registry.get(ContractOcrMetrics.STORAGE_OLDEST_AGE).gauge().value())
                .isEqualTo(coreRegistry
                        .get(ContractOcrMetrics.STORAGE_OLDEST_AGE)
                        .gauge()
                        .value());
    }

    private static List<Meter> gauges(MeterRegistry registry) {
        return registry.getMeters().stream()
                .filter(meter -> meter.getId().getType() == Meter.Type.GAUGE)
                .toList();
    }

    private static Set<Meter.Id> ids(MeterRegistry registry) {
        return gauges(registry).stream().map(Meter::getId).collect(Collectors.toSet());
    }
}
