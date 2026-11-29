package com.landy.contractocr.infra.s3;

/** 계약서 문서 S3 경로를 해석했을 때 얻는 소유자·업로드·문서 식별자 묶음이다. */
public record ContractOcrDocumentPrefix(Long userId, String jobId, String documentId) {}
