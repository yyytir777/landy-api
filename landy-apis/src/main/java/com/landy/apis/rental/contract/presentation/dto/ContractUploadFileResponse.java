package com.landy.apis.rental.contract.presentation.dto;

import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;

/** 신규 API는 업로드 대기 중 PUT descriptor를 포함하고, 조회·제출 완료 응답에는 포함하지 않는다. */
public record ContractUploadFileResponse(
        String fileId,
        int fileIndex,
        String contentType,
        long contentLength,
        String checksumSha256,
        ContractUploadDescriptor uploadDescriptor) {

    public static ContractUploadFileResponse of(
            String fileId,
            int fileIndex,
            String contentType,
            long contentLength,
            String checksumSha256,
            ContractUploadDescriptor uploadDescriptor) {
        return new ContractUploadFileResponse(
                fileId, fileIndex, contentType, contentLength, checksumSha256, uploadDescriptor);
    }
}
