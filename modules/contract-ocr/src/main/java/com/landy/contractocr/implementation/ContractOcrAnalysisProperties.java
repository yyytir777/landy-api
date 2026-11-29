package com.landy.contractocr.implementation;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import lombok.Getter;

/** 관리자 선택 분석의 개방 여부와 한 번의 최대 처리 시간을 정의한다. */
@Component
@Getter
public class ContractOcrAnalysisProperties {

    private final boolean enabled;
    private final Duration timeout;

    public ContractOcrAnalysisProperties(
            @Value("${contract-ocr.analysis.enabled:false}") boolean enabled,
            @Value("${contract-ocr.analysis.timeout:5m}") Duration timeout) {
        Assert.isTrue(timeout != null && !timeout.isNegative() && !timeout.isZero(), "OCR timeout은 양수여야 합니다.");
        this.enabled = enabled;
        this.timeout = timeout;
    }
}
