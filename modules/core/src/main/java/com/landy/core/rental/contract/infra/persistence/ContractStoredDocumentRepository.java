package com.landy.core.rental.contract.infra.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;

/**
 * stored document 조회와 수정/삭제용 pessimistic lock 조회를 제공한다.
 */
@Repository
public interface ContractStoredDocumentRepository extends JpaRepository<ContractStoredDocument, Long> {

    Optional<ContractStoredDocument> findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(
            UUID documentPublicId, Long userId);

    Slice<ContractStoredDocument> findAllByUserIdAndStatusAndDeletedAtIsNull(
            Long userId, ContractStoredDocumentStatus status, Pageable pageable);

    Slice<ContractStoredDocument> findAllByUserIdAndPropertyIdAndStatusAndDeletedAtIsNull(
            Long userId, Long propertyId, ContractStoredDocumentStatus status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractStoredDocument document
            where document.documentPublicId = :documentPublicId
              and document.userId = :userId
              and document.deletedAt is null
            """)
    Optional<ContractStoredDocument> findOwnedForUpdate(
            @Param("documentPublicId") UUID documentPublicId, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractStoredDocument document
            where document.documentPublicId = :documentPublicId
              and document.userId = :userId
            """)
    Optional<ContractStoredDocument> findOwnedForDeletion(
            @Param("documentPublicId") UUID documentPublicId, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select document
            from ContractStoredDocument document
            where document.documentPublicId = :documentPublicId
            """)
    Optional<ContractStoredDocument> findByDocumentPublicIdForUpdate(@Param("documentPublicId") UUID documentPublicId);
}
