package com.landy.core.rental.contract.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.core.rental.contract.application.ContractUploadTarget;
import com.landy.usecases.rental.contract.application.dto.ContractUploadCompletionResponse;

/** 업로드 결과를 잃은 클라이언트에 검증된 S3 버전을 돌려준다. 최종 DB 상태 변경은 submit이 담당한다. */
@Component
@RequiredArgsConstructor
public class ContractUploadCompletionReader {

    private final ContractSourceVerifier contractSourceVerifier;

    /** 소유권과 유효 기간이 확인된 DB 키로 원본을 검증하며 클라이언트가 지정한 키나 URL은 받지 않는다. */
    public ContractUploadCompletionResponse read(ContractUploadTarget target) {
        String versionId = contractSourceVerifier.verifyUploaded(target.source());
        return ContractUploadCompletionResponse.of(target.source().sourceId(), versionId);
    }
}
