package com.landy.contractocr.domain.event;

import java.util.List;
import java.util.UUID;

/** 검증된 원본이 관리자 검수를 기다린다는 사실이다. OCR 실행 명령이 아니다. */
public record ContractOcrSubmittedEvent(UUID jobId, List<UUID> documentIds) {

    public ContractOcrSubmittedEvent {
        documentIds = List.copyOf(documentIds);
    }
}
