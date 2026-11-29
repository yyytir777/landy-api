package com.landy.contractocr.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** 분석 활성 설정과 무관하게 attempt의 소유 테이블로 callback 처리 대상을 선택한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrCallbackTargetSelector {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager;
    private final ContractOcrAnalysisCallbackTarget analysis;
    private final ContractOcrLegacyCallbackTarget legacy;

    /** 신규 분석 테이블의 ID 소유 여부로 callback 대상을 선택한다. 분석 기능이 꺼져도 이미 시작한 작업의 callback 경로는 유지한다. */
    public ContractOcrCallbackTarget select(UUID id) {
        return contractOcrAnalysisManager.ownsAttempt(id) ? analysis : legacy;
    }
}
