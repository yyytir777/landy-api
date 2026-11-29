package com.landy.contractocr.application.dto;

import com.landy.contractocr.domain.type.ContractOcrFailureType;

/** Lambda worker가 실패 callback으로 전달하는 실패 유형과 재시도 가능 여부다. */
public record ContractOcrFailureCommand(
        int schemaVersion, String invocationId, ContractOcrFailureType errorType, boolean retryable) {}
