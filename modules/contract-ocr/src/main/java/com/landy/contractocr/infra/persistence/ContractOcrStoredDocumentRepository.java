package com.landy.contractocr.infra.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;

/** 보관 문서 행을 준비·활성화·삭제 완료하는 저장소다. 사용자 경로의 보존·삭제 처리와 같은 조건으로 같은 행을 잠근다. */
public interface ContractOcrStoredDocumentRepository extends Repository<ContractOcrStoredDocument, Long> {

    Optional<ContractOcrStoredDocument> findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(
            UUID documentPublicId, Long userId);

    /** 소유자의 삭제되지 않은 보관 행을 잠근다. 관리자 검수 저장이 사용자 draft 교체·삭제와 직렬화하는 조건이다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractOcrStoredDocument document
            where document.documentPublicId = :documentPublicId
              and document.userId = :userId
              and document.deletedAt is null
            """)
    Optional<ContractOcrStoredDocument> findOwnedForUpdate(
            @Param("documentPublicId") UUID documentPublicId, @Param("userId") Long userId);

    /** 보존·삭제 처리와 같은 행을 삭제 여부와 무관하게 잠가 활성화·삭제 시작·삭제 완료를 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractOcrStoredDocument document
            where document.documentPublicId = :documentPublicId
            """)
    Optional<ContractOcrStoredDocument> findByDocumentPublicIdForUpdate(
            @Param("documentPublicId") UUID documentPublicId);

    ContractOcrStoredDocument save(ContractOcrStoredDocument document);
}
