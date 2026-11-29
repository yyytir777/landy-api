package com.landy.contractocr.domain.event;

import java.util.UUID;

/** 비동기 실행기가 커밋한 요청의 고정된 원본 version을 다시 읽도록 식별자만 전달한다. */
public record ContractOcrAnalysisRequestedEvent(UUID analysisId) {}
