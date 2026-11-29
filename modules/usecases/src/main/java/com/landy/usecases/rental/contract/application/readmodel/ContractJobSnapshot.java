package com.landy.usecases.rental.contract.application.readmodel;

import java.time.Instant;
import java.util.List;

import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;

/**
 * job entity와 하위 document snapshot을 앱 응답 조립에 맞게 묶은 순수 읽기 모델이다.
 */
public record ContractJobSnapshot(
        String jobId,
        Long userId,
        Long propertyId,
        ExternalContractJobStatus status,
        List<ContractDocumentSnapshot> documents,
        Instant createdAt,
        Instant updatedAt,
        Instant expiresAt,
        Instant committedAt,
        Instant completedAt,
        Instant decisionCompletedAt) {

    public ContractJobSnapshot {
        documents = List.copyOf(documents);
    }

    /** 이전 worker/조회 호출부는 결정 완료 marker 없이 기존 분석 완료 시각을 전달한다. */
    public ContractJobSnapshot(
            String jobId,
            Long userId,
            Long propertyId,
            ExternalContractJobStatus status,
            List<ContractDocumentSnapshot> documents,
            Instant createdAt,
            Instant updatedAt,
            Instant expiresAt,
            Instant committedAt,
            Instant completedAt) {
        this(
                jobId,
                userId,
                propertyId,
                status,
                documents,
                createdAt,
                updatedAt,
                expiresAt,
                committedAt,
                completedAt,
                null);
    }
}
