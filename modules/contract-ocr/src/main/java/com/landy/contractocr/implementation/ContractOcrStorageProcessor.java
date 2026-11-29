package com.landy.contractocr.implementation;

import java.time.Duration;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrArtifactPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrPrefixPurgeTask;
import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.infra.s3.ContractOcrPrefixPurger;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;

/**
 * 선점된 사용자·관리자 storage 작업의 S3 보존 태그 적용·prefix 삭제를 트랜잭션 밖에서 실행한다. 결과와 실패는
 * {@link ContractOcrStorageOutboxRecorder}의 짧은 트랜잭션으로 확정한다.
 *
 * <p>사용자 경로(core)와 같은 행을 처리하므로 실패 기록(예외의 단순 클래스 이름·메시지)과 재시도 간격(30초부터 두 배씩 최대
 * 15분)을 core와 같게 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractOcrStorageProcessor {

    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(15);

    private final ContractOcrRetentionTagger contractOcrRetentionTagger;
    private final ContractOcrPrefixPurger contractOcrPrefixPurger;
    private final ContractOcrStorageOutboxRecorder contractOcrStorageOutboxRecorder;
    private final ObjectMapper objectMapper;

    /** 선점된 파일 작업을 실행하고 런타임 실패를 재시도 상태로 기록한다. 외부 I/O와 DB 결과 확정은 별도 단계로 처리한다. */
    public void execute(ContractOcrStorageMessage message) {
        try {
            switch (message.type()) {
                case PROMOTE_ARTIFACTS -> promote(message);
                case PURGE_PREFIX -> purge(message);
            }
        } catch (RuntimeException exception) {
            fail(message, exception);
        }
    }

    /** 지정 산출물의 S3 보존 태그를 먼저 적용한 뒤 보관 문서 활성화를 DB에서 확정한다. */
    private void promote(ContractOcrStorageMessage message) {
        ContractOcrArtifactPromotionTask task = read(message.payload(), ContractOcrArtifactPromotionTask.class);
        contractOcrRetentionTagger.markStored(task.references());
        contractOcrStorageOutboxRecorder.completePromotion(message.id(), task);
    }

    /** 문서 경로의 파일 삭제를 먼저 끝내고 보관 문서와 문서 참조의 삭제 완료를 기록한다. */
    private void purge(ContractOcrStorageMessage message) {
        ContractOcrPrefixPurgeTask task = read(message.payload(), ContractOcrPrefixPurgeTask.class);
        contractOcrPrefixPurger.purge(task.prefix());
        contractOcrStorageOutboxRecorder.completePurge(message.id(), task);
    }

    /** 파일 작업 실패를 outbox에 남겨 다음 회수에서 다시 시도하게 하고 식별자와 오류 유형만 로그로 알린다. */
    private void fail(ContractOcrStorageMessage message, RuntimeException exception) {
        Duration retryDelay = retryDelay(message.previousAttempts());
        contractOcrStorageOutboxRecorder.recordFailure(
                message.id(), exception.getClass().getSimpleName(), exception.getMessage(), retryDelay);
        log.error(
                "[ContractStorage] operation failed: eventId={}, type={}, errorType={}",
                message.id(),
                message.type(),
                exception.getClass().getSimpleName());
    }

    /** 반복 실패의 호출 간격을 30초부터 늘리되 15분 이내로 제한한다. 이 값은 재시도 가능 시각이며 실행 예약 자체는 아니다. */
    private Duration retryDelay(int previousAttempts) {
        long seconds = Math.min(30L * (1L << Math.min(previousAttempts, 5)), MAX_RETRY_DELAY.toSeconds());
        return Duration.ofSeconds(seconds);
    }

    /** 저장된 파일 작업 payload를 연산별 입력으로 복원하고 해석 실패를 재시도 가능한 처리 실패로 전달한다. */
    private <T> T read(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 storage outbox payload를 읽을 수 없습니다.", exception);
        }
    }
}
