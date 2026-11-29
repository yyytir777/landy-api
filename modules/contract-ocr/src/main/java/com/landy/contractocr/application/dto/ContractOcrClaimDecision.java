package com.landy.contractocr.application.dto;

/** worker claim 응답의 진행 여부다. 신규 분석과 배포 전에 시작한 attempt가 같은 HTTP 계약을 공유한다. */
public enum ContractOcrClaimDecision {
    PROCEED,
    STOP
}
