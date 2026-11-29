package com.landy.contractocr.implementation;

import java.time.Duration;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrLegacyPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrLegacyStorageMessage;
import com.landy.contractocr.domain.type.ContractOcrStorageOperationType;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;

/**
 * 선점된 attempt 보존 작업의 S3 보존 태그 적용을 트랜잭션 밖에서 실행한다.
 * 결과와 실패는 {@link ContractOcrLegacyPromotionRecorder}의 짧은 트랜잭션으로 확정하며 재시도 간격은 사용자·관리자 보존 작업과
 * 같다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyPromotionProcessor {

    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(15);

    private final ContractOcrRetentionTagger contractOcrRetentionTagger;
    private final ContractOcrLegacyPromotionRecorder contractOcrLegacyPromotionRecorder;
    private final ObjectMapper objectMapper;

    /** 지정 산출물의 S3 보존 태그를 먼저 적용한 뒤 현재 문서와 attempt 상태를 DB에서 확정한다. 런타임 실패는 재시도 상태로 기록한다. */
    public void execute(ContractOcrLegacyStorageMessage message) {
        try {
            ContractOcrLegacyPromotionTask task = read(message.payload());
            contractOcrRetentionTagger.markStored(task.references());
            contractOcrLegacyPromotionRecorder.completePromotion(message.id(), task);
        } catch (RuntimeException exception) {
            fail(message, exception);
        }
    }

    /** 파일 작업 실패를 outbox에 남겨 다음 회수에서 다시 시도하게 하고 식별자와 오류 유형만 로그로 알린다. */
    private void fail(ContractOcrLegacyStorageMessage message, RuntimeException exception) {
        Duration retryDelay = retryDelay(message.previousAttempts());
        contractOcrLegacyPromotionRecorder.recordFailure(
                message.id(), exception.getClass().getSimpleName(), exception.getMessage(), retryDelay);
        log.error(
                "[ContractStorage] operation failed: eventId={}, type={}, errorType={}",
                message.id(),
                ContractOcrStorageOperationType.PROMOTE_ARTIFACTS,
                exception.getClass().getSimpleName());
    }

    /** 반복 실패의 호출 간격을 30초부터 늘리되 15분 이내로 제한한다. 이 값은 재시도 가능 시각이며 실행 예약 자체는 아니다. */
    private Duration retryDelay(int previousAttempts) {
        long seconds = Math.min(30L * (1L << Math.min(previousAttempts, 5)), MAX_RETRY_DELAY.toSeconds());
        return Duration.ofSeconds(seconds);
    }

    /** 저장된 보존 payload를 작업 입력으로 복원하고 해석 실패를 재시도 가능한 처리 실패로 전달한다. */
    private ContractOcrLegacyPromotionTask read(String json) {
        try {
            return objectMapper.readValue(json, ContractOcrLegacyPromotionTask.class);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 storage outbox payload를 읽을 수 없습니다.", exception);
        }
    }
}
