package com.landy.contractocr.domain.entity;

/**
 * S3 object를 key, versionId, checksum으로 고정해 참조하는 값 객체다.
 *
 * <p>storage·action outbox payload와 보관 문서 컬럼에 그대로 저장되며 사용자 경로(core)가 같은 JSON을 읽는다. 구성 요소의
 * 이름과 순서를 core {@code ContractArtifactReference}와 같게 둔다.
 */
public record ContractOcrArtifactReference(String key, String versionId, String checksumSha256) {}
