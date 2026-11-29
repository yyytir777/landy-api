package com.landy.contractocr.implementation;

import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrLegacyAutoRegistrationTask;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrLegacyActionOutboxEvent;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyActionOutboxRepository;

/**
 * 이전 manual worker callback의 artifact 승격 후 등록을 호환 처리한다.
 * 신규 제출·수동 등록은 이 action outbox를 만들지 않는다. 이전 worker 모드 결과는 자동 등록하지 않는다.
 * 호출 트랜잭션과 함께 커밋되어 승격 성공과 복구 책임 사이에 빈 구간이 생기지 않는다.
 */
@Component
public class ContractOcrLegacyActionAppender {

    private final ContractOcrLegacyActionOutboxRepository contractOcrLegacyActionOutboxRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final boolean manualMode;

    public ContractOcrLegacyActionAppender(
            ContractOcrLegacyActionOutboxRepository contractOcrLegacyActionOutboxRepository,
            ObjectMapper objectMapper,
            @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) Clock clock,
            @Value("${contract.legacy-processing-mode:${contract.processing-mode:${CONTRACT_PROCESSING_MODE:manual}}}")
                    String processingMode) {
        this.contractOcrLegacyActionOutboxRepository = contractOcrLegacyActionOutboxRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.manualMode = "manual".equals(processingMode);
    }

    /** 이전 manual 모드 결과의 후속 등록 작업을 attempt당 한 번 적재한다. worker 모드 결과나 이미 적재한 작업은 추가하지 않는다. */
    public void enqueueAutoRegistration(
            UUID jobId, UUID documentId, UUID attemptId, ContractOcrArtifactReference draft) {
        if (!manualMode) {
            return;
        }
        String operationKey = "AUTO_REGISTER:" + attemptId;
        if (contractOcrLegacyActionOutboxRepository
                .findByOperationKeyAndDeletedAtIsNull(operationKey)
                .isPresent()) {
            return;
        }
        ContractOcrLegacyAutoRegistrationTask task =
                new ContractOcrLegacyAutoRegistrationTask(documentId, attemptId, draft);
        String payloadJson = json(task);
        ContractOcrLegacyActionOutboxEvent event = ContractOcrLegacyActionOutboxEvent.autoRegister(
                jobId, documentId, attemptId, payloadJson, clock.instant());
        contractOcrLegacyActionOutboxRepository.save(event);
    }

    /** 후속 등록 입력을 재시도 가능한 outbox payload로 직렬화한다. 실패하면 불완전한 작업을 저장하지 않도록 예외를 올린다. */
    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 action outbox payload를 직렬화할 수 없습니다.", exception);
        }
    }
}
