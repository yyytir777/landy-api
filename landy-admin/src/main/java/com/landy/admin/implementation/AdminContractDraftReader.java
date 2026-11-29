package com.landy.admin.implementation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminContractDocumentDraftResponse;
import com.landy.admin.application.dto.AdminContractOcrDraftResponse;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;

/** 검수 draft를 소유자 범위에서 읽고 개인정보 열람을 감사 기록에 남긴다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminContractDraftReader {

    private final AdminContractDocumentReader adminContractDocumentReader;
    private final AdminContractStoredDraftReader adminContractStoredDraftReader;

    /** 문서 소유자 범위에서 마지막 draft를 읽어 재검수 입력에 제공하고 관리자 개인정보 열람을 로그에 남긴다. */
    public AdminContractOcrDraftResponse getDraft(Long adminUserId, UUID documentId) {
        ContractOcrDocument document = adminContractDocumentReader.require(documentId);
        ContractOcrDraftValues values = readDraft(adminUserId, document);
        return new AdminContractOcrDraftResponse(documentId.toString(), values);
    }

    /** 새 검수 화면에는 활성 보관본 부재만 빈 결과로 알린다. 없는 문서와 손상·외부 장애는 기존 실패를 유지한다. */
    public Optional<AdminContractDocumentDraftResponse> findDraft(Long adminUserId, UUID documentId) {
        ContractOcrDocument document = adminContractDocumentReader.require(documentId);
        try {
            ContractOcrDraftValues values = readDraft(adminUserId, document);
            AdminContractDocumentDraftResponse response =
                    AdminContractDocumentDraftResponse.of(documentId.toString(), values);
            return Optional.of(response);
        } catch (ContractOcrException exception) {
            if (exception.getErrorCode() == ContractOcrErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND
                    || exception.getErrorCode() == ContractOcrErrorCode.CONTRACT_OCR_DRAFT_NOT_AVAILABLE) {
                return Optional.empty();
            }
            throw exception;
        }
    }

    /** 문서 소유자 범위로 보관본을 읽고 실제 개인정보 조회 성공에만 기존 관리자 열람 감사를 기록한다. */
    private ContractOcrDraftValues readDraft(Long adminUserId, ContractOcrDocument document) {
        String documentId = document.getDocumentPublicId().toString();
        ContractOcrDraftValues values = adminContractStoredDraftReader.readOwnedDraft(
                document.getUserId(), document.getJobPublicId(), document.getDocumentPublicId());
        log.info("[AdminContractOcr] draft 열람: adminUserId={}, documentId={}", adminUserId, documentId);
        return values;
    }
}
