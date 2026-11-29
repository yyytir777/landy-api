package com.landy.contractocr.application.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;

/**
 * S3 artifact를 stored retention으로 승격한 뒤 DB 상태를 확정하기 위한 사용자·관리자 보존 작업 payload다.
 *
 * <p>사용자 경로(core)와 같은 파티션의 행을 서로 처리하므로 core {@code ContractArtifactPromotionTask}와 JSON이 바이트까지 같아야
 * 한다: 키 순서는 {@code documentId, draft, warningCount, completeAnalysis, references}이고 원본 보존은 draft가 없어 키가
 * 빠진다(전역 non_null).
 */
@JsonPropertyOrder({"documentId", "draft", "warningCount", "completeAnalysis", "references"})
public record ContractOcrArtifactPromotionTask(
        UUID documentId,
        ContractOcrArtifactReference draft,
        @JsonProperty(required = true) int warningCount,
        List<ContractOcrArtifactReference> references) {

    public ContractOcrArtifactPromotionTask {
        references = List.copyOf(references);
    }

    /**
     * 이전 버전 인스턴스(롤링 배포 중이거나 롤백 후)가 이 필드를 필수 원시값으로 읽으므로 기존 payload와 같은 값을 남긴다.
     * 이전 worker 분석 완료 여부는 attempt 보존 작업에만 기록하며 사용자·관리자 작업은 항상 false다.
     */
    @JsonProperty("completeAnalysis")
    boolean completeAnalysis() {
        return false;
    }
}
