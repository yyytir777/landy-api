package com.landy.usecases.rental.contract.application.dto;

/** 저장소에서 검증한 원본 버전이다. 이 결과를 submit에 전달해야 계약서 제출이 완료된다. */
public record ContractUploadCompletionResponse(String fileId, String versionId) {

    public static ContractUploadCompletionResponse of(String fileId, String versionId) {
        return new ContractUploadCompletionResponse(fileId, versionId);
    }
}
