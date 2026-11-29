package com.landy.contractocr.application;

import java.util.List;

/**
 * worker 산출물 경로를 결정하는 소유자·업로드·문서·실행 식별자와 문서의 원본 목록이다.
 * 신규 분석은 analysisId를, 배포 전에 시작한 실행은 attemptId를 실행 식별자로 전달한다. 산출물 검증은 원본의 식별자와
 * 순서만 쓴다.
 */
public record ContractOcrArtifactScope(
        Long userId, String jobId, String documentId, String attemptId, List<ContractOcrSourceRef> sources) {

    public ContractOcrArtifactScope {
        sources = List.copyOf(sources);
    }
}
