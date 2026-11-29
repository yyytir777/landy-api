package com.landy.core.rental.contract.infra.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractDocument;

/**
 * document entity를 public id, user, job 기준으로 조회하는 JPA repository다.
 */
@Repository
public interface ContractDocumentRepository extends JpaRepository<ContractDocument, Long> {

    Optional<ContractDocument> findByDocumentPublicIdAndDeletedAtIsNull(UUID documentPublicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractDocument document
            where document.documentPublicId = :documentPublicId
              and document.deletedAt is null
            """)
    Optional<ContractDocument> findByDocumentPublicIdForUpdate(@Param("documentPublicId") UUID documentPublicId);

    Optional<ContractDocument> findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(UUID documentPublicId, Long userId);

    List<ContractDocument> findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(UUID jobPublicId);

    List<ContractDocument> findAllByUserIdAndJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(
            Long userId, UUID jobPublicId);

    @Query("""
            select count(document)
            from ContractDocument document
            where document.deletedAt is null
              and document.decisionStatus = com.landy.core.rental.contract.domain.type.ContractDecisionStatus.PENDING
              and document.analysisStatus <> com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.UPLOADING
            """)
    long countCapacityConsumingDocuments();
}
