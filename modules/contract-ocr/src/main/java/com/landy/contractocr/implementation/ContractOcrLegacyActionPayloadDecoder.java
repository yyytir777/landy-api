package com.landy.contractocr.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrLegacyAutoRegistrationTask;

/** 저장된 후속 작업 payload를 실행에 필요한 타입으로 읽는다. 해석 실패는 outbox 재시도 정책으로 전달한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyActionPayloadDecoder {

    private final ObjectMapper objectMapper;

    /** 저장된 후속 등록 payload를 실행 입력으로 복원한다. 해석 실패는 호출자에게 전달해 outbox 실패로 남긴다. */
    public ContractOcrLegacyAutoRegistrationTask autoRegistration(String payload) {
        try {
            return objectMapper.readValue(payload, ContractOcrLegacyAutoRegistrationTask.class);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 action outbox payload를 읽을 수 없습니다.", exception);
        }
    }
}
