package com.landy.core.rental.contract.infra.s3;

/**
 * S3 document prefix를 파싱했을 때 얻는 user, job, document 식별자 묶음이다.
 */
public record ContractDocumentPrefix(Long userId, String jobId, String documentId) {}
