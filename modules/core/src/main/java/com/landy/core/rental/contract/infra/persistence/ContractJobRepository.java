package com.landy.core.rental.contract.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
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

import com.landy.core.rental.contract.domain.entity.ContractJob;

/**
 * job entity를 public id와 user 기준으로 조회하고 목록 slice를 제공한다.
 */
@Repository
public interface ContractJobRepository extends JpaRepository<ContractJob, Long> {

    Optional<ContractJob> findByJobPublicIdAndUserIdAndDeletedAtIsNull(UUID jobPublicId, Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select job
            from ContractJob job
            where job.jobPublicId = :jobPublicId
              and job.deletedAt is null
            """)
    Optional<ContractJob> findByJobPublicIdForUpdate(@Param("jobPublicId") UUID jobPublicId);

    /** 모든 document 결정은 끝났지만 결과 알림 outbox가 아직 생성되지 않은 job을 찾는다. */
    @Query("""
            select job.jobPublicId
            from ContractJob job
            where job.deletedAt is null
              and job.status = com.landy.core.rental.contract.domain.type.ContractJobStatus.COMPLETED
              and job.resultNotifiedAt is null
              and exists (
                  select document.contractDocumentId
                  from ContractDocument document
                  where document.jobPublicId = job.jobPublicId
                    and document.deletedAt is null
              )
              and not exists (
                  select pending.contractDocumentId
                  from ContractDocument pending
                  where pending.jobPublicId = job.jobPublicId
                    and pending.deletedAt is null
                    and pending.decisionStatus = com.landy.core.rental.contract.domain.type.ContractDecisionStatus.PENDING
              )
            order by job.completedAt asc
            """)
    List<UUID> findSettledUnnotifiedJobIds(Pageable pageable);

    /** 최근 갱신 Job부터 조회하며, updatedAt이 같을 때 PK 역순을 tie-breaker로 사용해 페이지 정렬을 고정한다. */
    Slice<ContractJob> findAllByUserIdAndDeletedAtIsNullOrderByUpdatedAtDescContractJobIdDesc(
            Long userId, Pageable pageable);

    /** 만료되지 않은 진행 중 Job과 분석 종료 후 사용자 결정이 남은 Job을 활성 Job으로 조회한다. */
    @Query("""
            select job
            from ContractJob job
            where job.userId = :userId
              and job.deletedAt is null
              and (
                  (job.status <> com.landy.core.rental.contract.domain.type.ContractJobStatus.COMPLETED
                      and job.expiresAt > :now)
                  or exists (
                      select document.contractDocumentId
                      from ContractDocument document
                      where document.jobPublicId = job.jobPublicId
                        and document.deletedAt is null
                        and document.decisionStatus = com.landy.core.rental.contract.domain.type.ContractDecisionStatus.PENDING
                        and document.analysisStatus in (
                            com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.REVIEW_REQUIRED,
                            com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.RETRYABLE_FAILED,
                            com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.FINAL_FAILED
                        )
                  )
              )
            order by job.updatedAt desc, job.contractJobId desc
            """)
    Slice<ContractJob> findActiveJobs(@Param("userId") Long userId, @Param("now") LocalDateTime now, Pageable pageable);

    /** 사용자별 동시 계약서 접수 한도 계산을 위해 활성 Job 수를 센다. 활성 기준은 {@link #findActiveJobs}와 같다. */
    @Query("""
            select count(job)
            from ContractJob job
            where job.userId = :userId
              and job.deletedAt is null
              and (
                  (job.status <> com.landy.core.rental.contract.domain.type.ContractJobStatus.COMPLETED
                      and job.expiresAt > :now)
                  or exists (
                      select document.contractDocumentId
                      from ContractDocument document
                      where document.jobPublicId = job.jobPublicId
                        and document.deletedAt is null
                        and document.decisionStatus = com.landy.core.rental.contract.domain.type.ContractDecisionStatus.PENDING
                        and document.analysisStatus in (
                            com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.REVIEW_REQUIRED,
                            com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.RETRYABLE_FAILED,
                            com.landy.core.rental.contract.domain.type.ContractAnalysisStatus.FINAL_FAILED
                        )
                  )
              )
            """)
    long countActiveJobs(@Param("userId") Long userId, @Param("now") LocalDateTime now);
}
