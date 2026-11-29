package com.landy.contractocr.application.dto;

import java.time.Instant;

/** worker claim API의 진행 결정과 처리 기한이다. 필드 이름({@code decision}, {@code deadlineAt})은 배포된 worker와의 계약이다. */
public record ContractOcrClaimResponse(ContractOcrClaimDecision decision, Instant deadlineAt) {}
