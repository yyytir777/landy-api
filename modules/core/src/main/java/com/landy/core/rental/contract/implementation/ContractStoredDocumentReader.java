package com.landy.core.rental.contract.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.contract.infra.persistence.ContractStoredDocumentRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentListResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentSummary;

/** 사용자 소유 보관 문서의 목록·단건 조회와 삭제용 잠금 조회를 담당하며 호출 서비스의 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class ContractStoredDocumentReader {

    private final ContractStoredDocumentRepository repository;

    /** 사용자 소유의 삭제되지 않은 보관 문서만 상세 조회 대상으로 반환한다. */
    public ContractStoredDocument requireOwned(Long userId, UUID documentId) {
        return repository
                .findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND));
    }

    /** 소유 보관 문서를 삭제용 잠금으로 조회해 삭제 상태 검사와 변경을 직렬화한다. */
    public ContractStoredDocument lockForDeletion(Long userId, UUID documentId) {
        return repository
                .findOwnedForDeletion(documentId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND));
    }

    /** 활성 보관 문서만 사용자·선택 건물 기준으로 조회하며 1부터 시작하는 페이지 계약을 유지한다. */
    public ContractStoredDocumentListResponse getDocuments(Long userId, Long propertyId, int page, int size) {
        PageRequest pageable = PageRequest.of(page - 1, size);
        Slice<ContractStoredDocument> storedDocuments = propertyId == null
                ? repository.findAllByUserIdAndStatusAndDeletedAtIsNull(
                        userId, ContractStoredDocumentStatus.ACTIVE, pageable)
                : repository.findAllByUserIdAndPropertyIdAndStatusAndDeletedAtIsNull(
                        userId, propertyId, ContractStoredDocumentStatus.ACTIVE, pageable);
        List<ContractStoredDocumentSummary> summaries = storedDocuments.getContent().stream()
                .map(ContractStoredDocumentMapper::toSummary)
                .toList();
        return ContractStoredDocumentListResponse.of(summaries, page, size, storedDocuments.hasNext());
    }
}
