package com.landy.contractocr.implementation;

import java.time.Duration;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.application.dto.ContractOcrLegacyActionMessage;
import com.landy.contractocr.application.dto.ContractOcrLegacyAutoRegistrationTask;

/** 선점된 이전 후속 작업 한 건을 실행하고 성공 또는 backoff 재시도를 기록한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyActionProcessor {

    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(15);

    private final ContractOcrLegacyActionRecorder contractOcrLegacyActionRecorder;
    private final ContractOcrLegacyAutoRegistrar contractOcrLegacyAutoRegistrar;
    private final ContractOcrLegacyActionPayloadDecoder contractOcrLegacyActionPayloadDecoder;

    /** 선점된 후속 작업을 실행하고 성공 또는 재시도 상태를 기록한다. 업무 실행의 런타임 실패는 실패 기록 경로로 넘긴다. */
    public void execute(ContractOcrLegacyActionMessage message) {
        try {
            switch (message.type()) {
                case AUTO_REGISTER -> autoRegister(message);
            }
            contractOcrLegacyActionRecorder.recordSuccess(message.id());
        } catch (RuntimeException exception) {
            fail(message, exception);
        }
    }

    /** 이전 버전이 적재한 문서·attempt·draft 참조를 복원해 호환 등록 작업에 전달한다. */
    private void autoRegister(ContractOcrLegacyActionMessage message) {
        ContractOcrLegacyAutoRegistrationTask task =
                contractOcrLegacyActionPayloadDecoder.autoRegistration(message.payload());
        contractOcrLegacyAutoRegistrar.tryRegister(task.documentId(), task.attemptId(), task.draft());
    }

    /** 실패한 작업을 다음 회수에서 재시도할 수 있게 기록하고 식별자와 오류 유형만 로그에 남긴다. */
    private void fail(ContractOcrLegacyActionMessage message, RuntimeException exception) {
        Duration retryDelay = retryDelay(message.previousAttempts());
        contractOcrLegacyActionRecorder.recordFailure(
                message.id(), exception.getClass().getSimpleName(), exception.getMessage(), retryDelay);
        log.warn(
                "[ContractAction] operation failed: eventId={}, type={}, errorType={}",
                message.id(),
                message.type(),
                exception.getClass().getSimpleName());
    }

    /** 반복 실패가 외부 작업을 연속 호출하지 않도록 30초부터 늘어나며 최대 15분인 재시도 간격을 계산한다. */
    private Duration retryDelay(int previousAttempts) {
        long seconds = Math.min(30L * (1L << Math.min(previousAttempts, 5)), MAX_RETRY_DELAY.toSeconds());
        return Duration.ofSeconds(seconds);
    }
}
