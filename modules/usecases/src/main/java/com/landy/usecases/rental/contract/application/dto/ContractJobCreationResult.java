package com.landy.usecases.rental.contract.application.dto;

import java.util.Map;

import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/** 업로드 생성·멱등 재생 결과와 각 원본에 발급한 링크를 함께 전달한다. */
public record ContractJobCreationResult(
        ContractJobSnapshot job, Map<String, ContractUploadDescriptor> uploadDescriptors) {

    public ContractJobCreationResult {
        uploadDescriptors = Map.copyOf(uploadDescriptors);
    }

    public static ContractJobCreationResult of(
            ContractJobSnapshot job, Map<String, ContractUploadDescriptor> uploadDescriptors) {
        return new ContractJobCreationResult(job, uploadDescriptors);
    }
}
