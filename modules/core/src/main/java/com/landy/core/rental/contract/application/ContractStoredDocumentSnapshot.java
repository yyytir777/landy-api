package com.landy.core.rental.contract.application;

import java.time.LocalDateTime;
import java.util.UUID;

import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;

/**
 * stored document entity를 S3 draft 조회나 응답 조립에 쓰기 좋은 읽기 모델로 옮긴 값이다.
 */
public record ContractStoredDocumentSnapshot(
        UUID documentId,
        Long userId,
        Long propertyId,
        String s3Prefix,
        ContractStoredDocumentStatus status,
        ContractArtifactReference draftReference,
        int draftRevision,
        int warningCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
