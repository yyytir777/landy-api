package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractUploadTarget;
import com.landy.core.rental.contract.infra.s3.ContractPutUploadDescriptorIssuer;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;

/** 파일 정보와 업로드 만료 시각을 사용해 저장소 업로드 descriptor를 발급한다. */
@Component
@RequiredArgsConstructor
public class ContractUploadLinkIssuer {

    private final ContractPutUploadDescriptorIssuer contractPutUploadDescriptorIssuer;
    private final Clock clock;

    /** 신규 API의 멱등 재생도 PUT을 반환하되 제출·만료된 작업에는 더 이상 쓰기 링크를 발급하지 않는다. */
    public ContractJobCreationResult issuePutForCreation(ContractJobSnapshot job) {
        if (job.status() != ExternalContractJobStatus.UPLOADING
                || !job.expiresAt().isAfter(clock.instant())) {
            return ContractJobCreationResult.of(job, Map.of());
        }
        Map<String, ContractUploadDescriptor> uploadDescriptors = new LinkedHashMap<>();
        for (ContractDocumentSnapshot document : job.documents()) {
            for (ContractSourceSnapshot source : document.sources()) {
                ContractUploadTarget target = ContractUploadTarget.of(job, source);
                if (source.status() == ExternalContractSourceStatus.AWAITING_UPLOAD) {
                    uploadDescriptors.put(source.sourceId(), issuePut(target));
                }
            }
        }
        return ContractJobCreationResult.of(job, uploadDescriptors);
    }

    /** 계약서의 고정 메타데이터와 작업 만료 시각을 PUT 서명 조건으로 전달한다. */
    public ContractUploadDescriptor issuePut(ContractUploadTarget target) {
        ContractSourceSnapshot source = target.source();
        return contractPutUploadDescriptorIssuer.issue(
                source.objectKey(),
                source.contentType(),
                source.contentLength(),
                source.checksumSha256(),
                target.job().expiresAt());
    }
}
