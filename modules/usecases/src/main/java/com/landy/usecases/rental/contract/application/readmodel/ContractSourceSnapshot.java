package com.landy.usecases.rental.contract.application.readmodel;

import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;

/**
 * source entity를 upload descriptor와 응답 조립에 맞게 펼친 읽기 모델이다.
 */
public record ContractSourceSnapshot(
        String sourceId,
        int sourceIndex,
        ExternalContractSourceStatus status,
        String contentType,
        long contentLength,
        String checksumSha256,
        String objectKey,
        String objectVersionId) {}
