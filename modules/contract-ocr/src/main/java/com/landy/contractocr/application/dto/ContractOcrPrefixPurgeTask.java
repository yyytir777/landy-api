package com.landy.contractocr.application.dto;

import java.util.UUID;

/**
 * 보관 계약서 S3 prefix의 모든 version을 제거하기 위한 storage 작업 payload다. 사용자 경로(core)와 같은 파티션의 행을 서로
 * 처리하므로 core {@code ContractPrefixPurgeTask}와 같은 JSON({@code documentId, prefix})을 쓴다.
 */
public record ContractOcrPrefixPurgeTask(UUID documentId, String prefix) {}
