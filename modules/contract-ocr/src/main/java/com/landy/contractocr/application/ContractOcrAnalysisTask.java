package com.landy.contractocr.application;

import java.util.List;

/** analysisId를 기존 attemptId 필드에 전달하여 배포된 Lambda의 payload와 경로를 유지한다. */
public record ContractOcrAnalysisTask(
        String schemaVersion,
        String attemptId,
        String jobId,
        String documentId,
        Long userId,
        Long propertyId,
        List<ContractOcrAnalysisSource> sources) {

    public ContractOcrAnalysisTask {
        sources = List.copyOf(sources);
    }
}
