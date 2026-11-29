package com.landy.contractocr.infra.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrAnalysis;

public interface ContractOcrAnalysisRepository extends JpaRepository<ContractOcrAnalysis, Long> {

    boolean existsByAnalysisPublicId(UUID analysisId);

    Optional<ContractOcrAnalysis> findByAnalysisPublicIdAndDeletedAtIsNull(UUID analysisId);

    Optional<ContractOcrAnalysis> findFirstByDocumentPublicIdAndDeletedAtIsNullOrderByContractOcrAnalysisIdDesc(
            UUID documentId);

    @Query(
            "select analysis.documentPublicId from ContractOcrAnalysis analysis where analysis.analysisPublicId = :id and analysis.deletedAt is null")
    Optional<UUID> findDocumentId(@Param("id") UUID analysisId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select analysis from ContractOcrAnalysis analysis where analysis.analysisPublicId = :id and analysis.deletedAt is null")
    Optional<ContractOcrAnalysis> findForUpdate(@Param("id") UUID analysisId);
}
