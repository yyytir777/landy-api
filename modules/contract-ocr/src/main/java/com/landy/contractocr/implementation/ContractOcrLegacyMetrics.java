package com.landy.contractocr.implementation;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** 배포 전에 시작한 worker 실행의 callback 무시·시간 초과를 PII 없이 집계한다. meter 이름은 운영 대시보드 계약이다. */
@Component
public class ContractOcrLegacyMetrics {

    private final MeterRegistry registry;

    public ContractOcrLegacyMetrics(MeterRegistry registry) {
        this.registry = registry;
        // 이전 worker 발송 경로는 종료됐지만 운영 대시보드의 meter 계약은 0으로 유지한다.
        Gauge.builder("contract.ocr.outbox.backlog", this, ignored -> 0.0).register(registry);
        Gauge.builder("contract.ocr.outbox.oldest.age.seconds", this, ignored -> 0.0)
                .register(registry);
    }

    /** 실제로 회수한 이전 worker 시간 초과 건수만 운영 지표에 더한다. */
    public void recordTimeout(int count) {
        if (count > 0) {
            registry.counter("contract.ocr.attempts", "result", "timeout").increment(count);
        }
    }

    /** 무시한 callback을 사유별로 집계해 중복·오래된 실행의 유입을 관측한다. */
    public void recordIgnoredCallback(String reason) {
        registry.counter("contract.ocr.callbacks", "result", "ignored", "reason", reason)
                .increment();
    }
}
