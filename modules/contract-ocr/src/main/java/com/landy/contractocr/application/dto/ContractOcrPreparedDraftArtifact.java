package com.landy.contractocr.application.dto;

/** 저장소에 쓰기 전 직렬화된 draft body와 checksum(base64·소문자 hex)을 함께 담는 값이다. */
public record ContractOcrPreparedDraftArtifact(
        ContractOcrDraftArtifact artifact, byte[] bytes, String checksumSha256, String checksumHex) {

    public ContractOcrPreparedDraftArtifact {
        bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }
}
