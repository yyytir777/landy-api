package com.landy.contractocr.implementation;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import lombok.Getter;

/**
 * OCR worker가 호출하는 내부 callback API의 HMAC 인증 설정을 보관한다.
 *
 * <p>callback 진입점과 선택 분석 요청만 쓰므로 이 모듈을 포함하는 실행 문맥에서만 비밀키를 요구한다.
 */
@Getter
@Component
public class ContractOcrCallbackProperties {

    private final String secret;
    private final Duration allowedClockSkew;
    private final int maxBodyBytes;

    public ContractOcrCallbackProperties(
            @Value("${contract-ocr.callback.secret}") String secret,
            @Value("${contract-ocr.callback.allowed-clock-skew:5m}") Duration allowedClockSkew,
            @Value("${contract-ocr.callback.max-body-bytes:1048576}") int maxBodyBytes) {
        Assert.hasText(secret, "contract-ocr.callback.secret은 필수입니다.");
        Assert.isTrue(
                allowedClockSkew != null && !allowedClockSkew.isNegative(),
                "contract-ocr.callback.allowed-clock-skew는 0 이상이어야 합니다.");
        Assert.isTrue(maxBodyBytes > 0, "contract-ocr.callback.max-body-bytes는 양수여야 합니다.");
        this.secret = secret;
        this.allowedClockSkew = allowedClockSkew;
        this.maxBodyBytes = maxBodyBytes;
    }
}
