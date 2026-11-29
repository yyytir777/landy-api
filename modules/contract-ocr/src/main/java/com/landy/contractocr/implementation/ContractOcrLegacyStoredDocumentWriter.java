package com.landy.contractocr.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;

/** 이전 worker 결과를 보관할 행을 준비하고 보존이 끝난 draft로 활성화한다. 사용자 조회·교체·삭제는 사용자 경로가 담당한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyStoredDocumentWriter {

    private final ContractOcrStoredDocumentRepository contractOcrStoredDocumentRepository;

    /** 이전 worker 결과를 보존하기 위한 문서 행을 준비하며 중복 callback에서는 같은 식별자의 보관 행을 재사용한다. */
    @Transactional
    public void prepare(UUID documentId, Long userId, Long propertyId, String documentPrefix) {
        // 중복 callback은 같은 행을 재사용하되 소유자·건물·prefix가 달라지면 데이터 혼합을 거부한다.
        ContractOcrStoredDocument document = findOrCreate(documentId, userId, propertyId, documentPrefix);
        document.validateIdentity(userId, propertyId, documentPrefix);
    }

    /** 보존을 마친 draft를 활성 보관본으로 연결하되 기존 행의 소유자·건물·경로 일치를 확인한다. */
    @Transactional
    public void activate(
            UUID documentId,
            Long userId,
            Long propertyId,
            String documentPrefix,
            ContractOcrArtifactReference draft,
            int warningCount) {
        ContractOcrStoredDocument document = findOrCreate(documentId, userId, propertyId, documentPrefix);
        document.validateIdentity(userId, propertyId, documentPrefix);
        document.activate(draft, warningCount);
    }

    /** 소유자의 활성 보관 행을 찾고 없으면 STORING 초기 상태로 만든다. */
    private ContractOcrStoredDocument findOrCreate(
            UUID documentId, Long userId, Long propertyId, String documentPrefix) {
        return contractOcrStoredDocumentRepository
                .findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, userId)
                .orElseGet(() -> contractOcrStoredDocumentRepository.save(
                        ContractOcrStoredDocument.storing(documentId, userId, propertyId, documentPrefix)));
    }
}
