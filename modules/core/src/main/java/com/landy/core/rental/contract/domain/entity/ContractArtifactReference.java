package com.landy.core.rental.contract.domain.entity;

/**
 * S3 object를 key, versionId, checksum으로 고정해 참조하는 값 객체다.
 */
public record ContractArtifactReference(String key, String versionId, String checksumSha256) {}
