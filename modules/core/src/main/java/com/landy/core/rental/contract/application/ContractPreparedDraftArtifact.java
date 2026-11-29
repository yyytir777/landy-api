package com.landy.core.rental.contract.application;

import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;

/** 저장소에 쓰기 전 직렬화된 draft body와 checksum을 함께 담는 값 객체다. */
public record ContractPreparedDraftArtifact(
        ContractDraftArtifact artifact, byte[] bytes, String checksumSha256, String checksumHex) {

    public ContractPreparedDraftArtifact {
        bytes = bytes.clone();
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }
}
