package com.landy.contractocr.application.dto;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;

/** worker callback이 전달한 S3 산출물 참조다. */
public record ContractOcrArtifactCommand(String key, String versionId, String checksumSha256) {

    public ContractOcrArtifactReference toArtifact() {
        return new ContractOcrArtifactReference(key, versionId, checksumSha256);
    }
}
