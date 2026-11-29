package com.landy.admin.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminContractOcrSourceView;
import com.landy.admin.application.dto.AdminContractOcrSourceViewResponse;
import com.landy.admin.infra.s3.AdminContractPresignedViewUrl;
import com.landy.admin.infra.s3.AdminContractSourceViewUrlIssuer;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.domain.type.ContractOcrSourceStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminContractSourceViewReader {

    private final AdminContractDocumentReader documents;
    private final ContractOcrSourceRepository sourceRepository;
    private final AdminContractSourceViewUrlIssuer viewUrlIssuer;

    /** 업로드 대기 원본을 제외하고 저장된 객체 버전에 대한 임시 열람 URL을 원본 순서대로 발급한다. URL 발급 대상과 관리자 ID를 감사 로그에 남긴다. */
    public AdminContractOcrSourceViewResponse getSourceViewUrls(Long adminUserId, UUID documentId) {
        documents.require(documentId);
        List<ContractOcrSource> sources =
                sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(documentId).stream()
                        .filter(source -> source.getStatus() != ContractOcrSourceStatus.AWAITING_UPLOAD)
                        .toList();
        if (sources.isEmpty()) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_SOURCE_NOT_FOUND);
        }
        log.info(
                "[AdminContractOcr] 원본 열람 URL 발급: adminUserId={}, documentId={}, sourceCount={}",
                adminUserId,
                documentId,
                sources.size());
        List<AdminContractOcrSourceView> views = sources.stream()
                .map(source -> {
                    AdminContractPresignedViewUrl presigned =
                            viewUrlIssuer.issue(source.getObjectKey(), source.getObjectVersionId());
                    return new AdminContractOcrSourceView(
                            source.getSourcePublicId().toString(),
                            source.getSourceIndex(),
                            source.getContentType(),
                            presigned.url(),
                            presigned.expiresAt());
                })
                .toList();
        return new AdminContractOcrSourceViewResponse(views);
    }
}
