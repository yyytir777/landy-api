package com.landy.core.rental.contract.application.dto;

import java.util.UUID;

/**
 * 보관 계약서 S3 prefix의 모든 version을 제거하기 위한 storage 작업 payload다.
 */
public record ContractPrefixPurgeTask(UUID documentId, String prefix) {}
