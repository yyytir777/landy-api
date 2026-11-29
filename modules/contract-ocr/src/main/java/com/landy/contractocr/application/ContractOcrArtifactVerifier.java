package com.landy.contractocr.application;

import java.util.List;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;

/** worker callback 산출물의 경로·버전·체크섬·암호화 조건을 실행 범위 기준으로 검증하는 출력 포트다. */
public interface ContractOcrArtifactVerifier {

    void verifyTextExtraction(
            ContractOcrArtifactScope scope,
            ContractOcrArtifactReference transcript,
            List<ContractOcrNormalizedPageArtifact> normalizedPages);

    void verifyLlm(ContractOcrArtifactScope scope, ContractOcrArtifactReference draft);
}
