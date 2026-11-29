package com.landy.contractocr.infra.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrDocument;

/** 계약서 문서 행을 조회·잠근다. 문서 행을 만들거나 지우지 않으며 변경은 호출 트랜잭션의 변경 감지로 반영한다. */
public interface ContractOcrDocumentRepository extends Repository<ContractOcrDocument, Long> {

    Optional<ContractOcrDocument> findByDocumentPublicIdAndDeletedAtIsNull(UUID documentPublicId);

    /** 사용자 행을 먼저 잠그기 위해 엔티티를 영속성 컨텍스트에 적재하지 않고 소유자만 조회한다. */
    @Query("""
            select document.userId
            from ContractOcrDocument document
            where document.documentPublicId = :documentPublicId and document.deletedAt is null
            """)
    Optional<Long> findOwnerIdByDocumentPublicId(@Param("documentPublicId") UUID documentPublicId);

    /** 사용자 경로의 문서 잠금과 같은 행을 PESSIMISTIC_WRITE로 잠가 제출·재시도·결정·탈퇴와 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractOcrDocument document
            where document.documentPublicId = :documentPublicId
              and document.deletedAt is null
            """)
    Optional<ContractOcrDocument> findByDocumentPublicIdForUpdate(@Param("documentPublicId") UUID documentPublicId);

    List<ContractOcrDocument> findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(UUID jobPublicId);

    /** 아직 결정되지 않은 제출 문서 수다. 사용자 접수와 같은 기준으로 전역 검수 한도를 센다. */
    @Query("""
            select count(document)
            from ContractOcrDocument document
            where document.deletedAt is null
              and document.decisionStatus = com.landy.contractocr.domain.type.ContractOcrDecisionStatus.PENDING
              and document.analysisStatus <> com.landy.contractocr.domain.type.ContractOcrAnalysisStatus.UPLOADING
            """)
    long countCapacityConsumingDocuments();

    /** 같은 트랜잭션의 집계 재계산이 문서를 다시 읽기 전에 변경을 DB에 반영한다. */
    void flush();
}
