package com.landy.core.rental.contract.application.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;

/**
 * S3 artifact를 stored retention으로 승격한 뒤 DB 상태를 확정하기 위한 storage 작업 payload다.
 * 원본 보존은 draft 없이, 검수 draft 보존은 활성화할 draft와 경고 수를 함께 담는다.
 */
@JsonPropertyOrder({"documentId", "draft", "warningCount", "completeAnalysis", "references"})
public record ContractArtifactPromotionTask(
        UUID documentId,
        ContractArtifactReference draft,
        @JsonProperty(required = true) int warningCount,
        List<ContractArtifactReference> references) {

    public ContractArtifactPromotionTask {
        references = List.copyOf(references);
    }

    /**
     * 이전 버전 인스턴스(롤링 배포 중이거나 롤백 후)가 이 필드를 필수 원시값으로 읽으므로 기존 payload와 같은 값을 남긴다.
     * 이전 worker 분석 완료 여부는 contract-ocr가 attempt 보존 작업에만 기록하며, 사용자 흐름 작업은 항상 false다.
     */
    @JsonProperty("completeAnalysis")
    boolean completeAnalysis() {
        return false;
    }
}
