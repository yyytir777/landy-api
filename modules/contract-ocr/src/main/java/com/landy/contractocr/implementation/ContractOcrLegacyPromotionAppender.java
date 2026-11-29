package com.landy.contractocr.implementation;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrLegacyPromotionTask;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.domain.event.ContractOcrLegacyStorageReadyEvent;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrStorageOutboxRepository;

/** 이전 worker 완료 산출물의 보존 작업을 attempt당 한 번 적재해 중복 callback이 작업을 늘리지 않게 한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyPromotionAppender {

    private final ContractOcrStorageOutboxRepository contractOcrStorageOutboxRepository;
    private final ObjectMapper objectMapper;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    private final ApplicationEventPublisher applicationEventPublisher;

    /** 호출 트랜잭션과 함께 보존 작업을 저장하고, 커밋 뒤 보존 신호로 회수 처리를 깨운다. */
    public void enqueue(
            UUID jobId,
            UUID documentId,
            UUID attemptId,
            ContractOcrArtifactReference draft,
            int warningCount,
            List<ContractOcrArtifactReference> references) {
        String operationKey = "PROMOTE:" + attemptId;
        // worker가 성공 callback을 다시 보내도 같은 attempt의 보존 작업은 한 번만 적재한다.
        if (contractOcrStorageOutboxRepository
                .findByOperationKeyAndDeletedAtIsNull(operationKey)
                .isPresent()) {
            return;
        }
        ContractOcrLegacyPromotionTask task =
                new ContractOcrLegacyPromotionTask(documentId, attemptId, draft, warningCount, true, references);
        String payloadJson = json(task);
        ContractOcrStorageOutboxEvent event = ContractOcrStorageOutboxEvent.promoteAttempt(
                jobId, documentId, attemptId, payloadJson, clock.instant());
        contractOcrStorageOutboxRepository.save(event);
        applicationEventPublisher.publishEvent(new ContractOcrLegacyStorageReadyEvent());
    }

    /** 파일 작업 입력을 outbox에 보관할 JSON으로 만들고 직렬화 실패는 저장 트랜잭션에 전달한다. */
    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 storage outbox payload를 직렬화할 수 없습니다.", exception);
        }
    }
}
