package com.landy.contractocr.application.dto;

import com.landy.contractocr.application.ContractOcrNormalizedPageArtifact;

/** OCR 과정에서 원본 한 장을 정규화한 이미지 산출물이다. */
public record ContractOcrNormalizedPageCommand(String sourceId, int pageIndex, ContractOcrArtifactCommand artifact) {

    public ContractOcrNormalizedPageArtifact toArtifact() {
        return new ContractOcrNormalizedPageArtifact(sourceId, pageIndex, artifact.toArtifact());
    }
}
