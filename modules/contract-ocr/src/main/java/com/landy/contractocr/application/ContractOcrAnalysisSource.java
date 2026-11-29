package com.landy.contractocr.application;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 기존 worker schemaVersion 1의 source JSON 필드를 그대로 유지한다. */
public record ContractOcrAnalysisSource(
        String sourceId,
        @JsonProperty(required = true) int sourceIndex,
        String objectKey,
        String objectVersionId,
        String checksumSha256,
        String contentType,
        @JsonProperty(required = true) long contentLength) {}
