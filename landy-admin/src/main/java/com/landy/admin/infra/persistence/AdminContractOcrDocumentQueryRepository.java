package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;

/**
 * 계약서 검수 대기와 완료 목록의 관리자 전용 조회다.
 *
 * <p>대기 목록은 생성 순, 완료 목록은 최근 변경 순이다. 정렬·필터 속성 이름이 생성 SQL과 페이지 집계를 정하므로 관리자 목록
 * 응답이 지금과 같도록 바꾸지 않는다.
 */
public interface AdminContractOcrDocumentQueryRepository extends Repository<ContractOcrDocument, Long> {

    Page<ContractOcrDocument> findAllByDecisionStatusAndAnalysisStatusInAndDeletedAtIsNullOrderByCreatedAtAsc(
            ContractOcrDecisionStatus decisionStatus,
            Collection<ContractOcrAnalysisStatus> analysisStatuses,
            Pageable pageable);

    Page<ContractOcrDocument> findAllByDecisionStatusInAndDeletedAtIsNullOrderByUpdatedAtDesc(
            Collection<ContractOcrDecisionStatus> decisionStatuses, Pageable pageable);

    Page<ContractOcrDocument>
            findAllByJobPublicIdAndDecisionStatusAndAnalysisStatusInAndDeletedAtIsNullOrderByCreatedAtAsc(
                    UUID jobPublicId,
                    ContractOcrDecisionStatus decisionStatus,
                    Collection<ContractOcrAnalysisStatus> analysisStatuses,
                    Pageable pageable);

    Page<ContractOcrDocument> findAllByJobPublicIdAndDecisionStatusInAndDeletedAtIsNullOrderByUpdatedAtDesc(
            UUID jobPublicId, Collection<ContractOcrDecisionStatus> decisionStatuses, Pageable pageable);

    @Query("""
        select d from ContractOcrDocument d
        where d.deletedAt is null
          and d.decisionStatus in :decisions
          and (:pending = false or d.analysisStatus in :analysisStatuses)
          and (:uploadId is null or d.jobPublicId = :uploadId)
          and (:userId is null or d.userId = :userId)
          and (:propertyId is null or d.propertyId = :propertyId)
          and (:tenantId is null or d.tenantId = :tenantId)
          and (:documentStatus is null or d.decisionStatus = :documentStatus)
          and (cast(:createdStart as timestamp) is null or d.createdAt >= :createdStart)
          and (cast(:createdEnd as timestamp) is null or d.createdAt < :createdEnd)
          and (cast(:updatedStart as timestamp) is null or d.updatedAt >= :updatedStart)
          and (cast(:updatedEnd as timestamp) is null or d.updatedAt < :updatedEnd)
        """)
    Page<ContractOcrDocument> findAllByAdminFilter(
            @Param("decisions") Collection<ContractOcrDecisionStatus> decisions,
            @Param("analysisStatuses") Collection<ContractOcrAnalysisStatus> analysisStatuses,
            @Param("pending") boolean pending,
            @Param("uploadId") UUID uploadId,
            @Param("userId") Long userId,
            @Param("propertyId") Long propertyId,
            @Param("tenantId") Long tenantId,
            @Param("documentStatus") ContractOcrDecisionStatus documentStatus,
            @Param("createdStart") LocalDateTime createdStart,
            @Param("createdEnd") LocalDateTime createdEnd,
            @Param("updatedStart") LocalDateTime updatedStart,
            @Param("updatedEnd") LocalDateTime updatedEnd,
            Pageable pageable);
}
