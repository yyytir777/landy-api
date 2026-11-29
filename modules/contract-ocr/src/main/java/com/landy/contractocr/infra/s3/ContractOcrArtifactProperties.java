package com.landy.contractocr.infra.s3;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import lombok.Getter;

/**
 * 계약서 draft와 worker가 만든 추출 텍스트·정규화 이미지 산출물의 최대 크기 제한이다. draft 제한은 사용자 경로(core)와 같은 키를
 * 같은 기본값으로 읽는다.
 */
@Getter
@Component
public class ContractOcrArtifactProperties {

    private final long draftMaxBytes;
    private final long transcriptMaxBytes;
    private final long normalizedImageMaxBytes;

    public ContractOcrArtifactProperties(
            @Value("${contract-ocr.s3.draft-max-bytes:1048576}") long draftMaxBytes,
            @Value("${contract-ocr.s3.transcript-max-bytes:5242880}") long transcriptMaxBytes,
            @Value("${contract-ocr.s3.normalized-image-max-bytes:20971520}") long normalizedImageMaxBytes) {
        Assert.isTrue(draftMaxBytes > 0, "contract-ocr.s3.draft-max-bytes는 양수여야 합니다.");
        Assert.isTrue(transcriptMaxBytes > 0, "contract-ocr.s3.transcript-max-bytes는 양수여야 합니다.");
        Assert.isTrue(normalizedImageMaxBytes > 0, "contract-ocr.s3.normalized-image-max-bytes는 양수여야 합니다.");
        this.draftMaxBytes = draftMaxBytes;
        this.transcriptMaxBytes = transcriptMaxBytes;
        this.normalizedImageMaxBytes = normalizedImageMaxBytes;
    }
}
