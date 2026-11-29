package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrLegacyActionMessage;
import com.landy.contractocr.domain.entity.ContractOcrLegacyActionOutboxEvent;
import com.landy.contractocr.domain.type.ContractOcrLegacyActionStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyActionOutboxRepository;

/**
 * 이전 후속 액션 outbox의 선점과 결과 기록을 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 실제 작업은 이 두 커밋 사이에서 트랜잭션 없이 실행된다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyActionRecorder {

    private static final Duration STALE_PROCESSING = Duration.ofMinutes(15);

    private final ContractOcrLegacyActionOutboxRepository contractOcrLegacyActionOutboxRepository;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 처리할 건을 PROCESSING으로 선점한다. 앞선 실행이 남긴 stale PROCESSING도 함께 회수한다. */
    @Transactional
    public List<ContractOcrLegacyActionMessage> claim(int batchSize) {
        Instant now = clock.instant();
        LocalDateTime localNow = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        // 업무 시각(available_at·last_attempted_at)은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 Clock 시각(KST)으로 쓴다.
        contractOcrLegacyActionOutboxRepository.recoverStaleProcessing(
                LocalDateTime.now(clock),
                localNow,
                LocalDateTime.ofInstant(now.minus(STALE_PROCESSING), ZoneOffset.UTC));
        List<ContractOcrLegacyActionMessage> messages = new ArrayList<>();
        List<ContractOcrLegacyActionOutboxEvent> readyEvents =
                contractOcrLegacyActionOutboxRepository.findReadyForUpdate(localNow, PageRequest.of(0, batchSize));
        for (ContractOcrLegacyActionOutboxEvent event : readyEvents) {
            event.claim(now);
            messages.add(new ContractOcrLegacyActionMessage(
                    event.getContractActionOutboxId(),
                    event.getOperationType(),
                    event.getPayloadJson(),
                    event.getAttempts()));
        }
        return messages;
    }

    /** 선점한 작업만 성공으로 확정해 아직 실행하지 않은 후속 작업이 완료 처리되지 않게 한다. */
    @Transactional
    public void recordSuccess(Long id) {
        ContractOcrLegacyActionOutboxEvent event =
                contractOcrLegacyActionOutboxRepository.findByIdForUpdate(id).orElseThrow();
        if (event.getStatus() != ContractOcrLegacyActionStatus.PROCESSING) {
            throw new IllegalStateException("claim된 action outbox만 완료할 수 있습니다.");
        }
        event.succeed(clock.instant());
    }

    /** 이미 다른 경로가 상태를 옮겼으면 건드리지 않는다. */
    @Transactional
    public void recordFailure(Long id, String errorType, String errorMessage, Duration retryDelay) {
        ContractOcrLegacyActionOutboxEvent event =
                contractOcrLegacyActionOutboxRepository.findByIdForUpdate(id).orElse(null);
        if (event == null || event.getStatus() != ContractOcrLegacyActionStatus.PROCESSING) {
            return;
        }
        event.fail(clock.instant(), errorType, errorMessage, clock.instant().plus(retryDelay));
    }
}
