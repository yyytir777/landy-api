package com.landy.contractocr.application.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;

/**
 * 이전 worker 완료 산출물을 보존한 뒤 문서를 검수 대기로 확정하기 위한 storage outbox payload다.
 * 배포 전에 적재된 행과 같은 JSON 형태를 유지하도록 필드 구성을 바꾸지 않는다.
 */
public record ContractOcrLegacyPromotionTask(
        UUID documentId,
        UUID attemptId,
        ContractOcrArtifactReference draft,
        @JsonProperty(required = true) int warningCount,
        @JsonProperty(required = true) boolean completeAnalysis,
        List<ContractOcrArtifactReference> references) {

    public ContractOcrLegacyPromotionTask {
        references = List.copyOf(references);
    }
}
