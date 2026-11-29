package com.landy.core.rental.contract.infra.s3;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import lombok.Getter;

/**
 * 계약서 draft artifact의 최대 크기 제한을 보관한다. worker의 추출 텍스트·정규화 이미지 제한은 contract-ocr가 보관한다.
 */
@Getter
@Component
public class ContractArtifactProperties {

    private final long draftMaxBytes;

    public ContractArtifactProperties(@Value("${contract-ocr.s3.draft-max-bytes:1048576}") long draftMaxBytes) {
        Assert.isTrue(draftMaxBytes > 0, "contract-ocr.s3.draft-max-bytes는 양수여야 합니다.");
        this.draftMaxBytes = draftMaxBytes;
    }
}
