package com.landy.contractocr.infra.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrJob;

/** 업로드 묶음(job)의 조회·잠금과 결과 알림 회수 대상 탐색을 담당한다. 행은 사용자 경로만 만든다. */
public interface ContractOcrJobRepository extends Repository<ContractOcrJob, Long> {

    Optional<ContractOcrJob> findByJobPublicIdAndUserIdAndDeletedAtIsNull(UUID jobPublicId, Long userId);

    /** 사용자 경로의 job 잠금과 같은 행을 PESSIMISTIC_WRITE로 잠가 집계 재계산과 결과 적재를 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select job
            from ContractOcrJob job
            where job.jobPublicId = :jobPublicId
              and job.deletedAt is null
            """)
    Optional<ContractOcrJob> findByJobPublicIdForUpdate(@Param("jobPublicId") UUID jobPublicId);

    /** 모든 문서 결정은 끝났지만 결과 알림 outbox가 아직 생성되지 않은 job을 완료 시각 순으로 찾는다. 기준은 사용자 경로와 같다. */
    @Query("""
            select job.jobPublicId
            from ContractOcrJob job
            where job.deletedAt is null
              and job.status = com.landy.contractocr.domain.type.ContractOcrJobStatus.COMPLETED
              and job.resultNotifiedAt is null
              and exists (
                  select document.contractDocumentId
                  from ContractOcrDocument document
                  where document.jobPublicId = job.jobPublicId
                    and document.deletedAt is null
              )
              and not exists (
                  select pending.contractDocumentId
                  from ContractOcrDocument pending
                  where pending.jobPublicId = job.jobPublicId
                    and pending.deletedAt is null
                    and pending.decisionStatus = com.landy.contractocr.domain.type.ContractOcrDecisionStatus.PENDING
              )
            order by job.completedAt asc
            """)
    List<UUID> findSettledUnnotifiedJobIds(Pageable pageable);
}
