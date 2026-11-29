package com.landy.contractocr.implementation;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;

/** 관리자가 분석을 요청하기 전에 활성 설정과 callback 비밀키 준비 상태를 확인한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrAnalysisAvailability {

    private final ContractOcrAnalysisProperties properties;
    private final ContractOcrCallbackProperties callbackProperties;

    /** 분석 요청이 비활성화되었거나 callback 비밀키가 준비되지 않았으면 유료 작업을 만들기 전에 거절한다. */
    public void requireEnabled() {
        if (!properties.isEnabled() || !StringUtils.hasText(callbackProperties.getSecret())) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_DISABLED);
        }
    }
}
