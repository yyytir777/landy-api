package com.landy.core.rental.contract.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractStorageOutboxEvent;
import com.landy.core.rental.contract.domain.type.ContractStorageOperationType;

@Repository
public interface ContractStorageOutboxRepository extends JpaRepository<ContractStorageOutboxEvent, Long> {

    Optional<ContractStorageOutboxEvent> findByOperationKeyAndDeletedAtIsNull(String operationKey);

    List<ContractStorageOutboxEvent> findAllByDocumentPublicIdAndOperationTypeAndDeletedAtIsNull(
            UUID documentPublicId, ContractStorageOperationType operationType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select event from ContractStorageOutboxEvent event where event.contractStorageOutboxId = :id")
    Optional<ContractStorageOutboxEvent> findByIdForUpdate(@Param("id") Long id);

    /**
     * 여러 인스턴스가 같은 작업을 선점하지 않도록 실행 가능한 저장 작업을 FOR UPDATE SKIP LOCKED로 조회한다.
     * 배포 전에 시작한 worker attempt의 보존 작업은 contract-ocr가 선점·확정하므로 제외한다.
     */
    @Query(value = """
                    select *
                    from contract_storage_outbox
                    where deleted_at is null
                      and attempt_public_id is null
                      and status in ('PENDING', 'FAILED')
                      and available_at <= :now
                    order by created_at asc
                    for update skip locked
                    """, nativeQuery = true)
    List<ContractStorageOutboxEvent> findReadyForUpdate(@Param("now") LocalDateTime now, Pageable pageable);

    /**
     * 처리 도중 프로세스 종료로 방치된 PROCESSING 작업을 재시도 가능한 FAILED 상태로 되돌린다. attempt 보존 작업은 contract-ocr가
     * 회수한다. 재시도 가능 시각·선점 기준 시각은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 애플리케이션 Clock(KST) 시각이다.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
                    update contract_storage_outbox
                    set status = 'FAILED',
                        available_at = :availableAt,
                        updated_at = :updatedAt
                    where deleted_at is null
                      and attempt_public_id is null
                      and status = 'PROCESSING'
                      and last_attempted_at < :staleBefore
                    """, nativeQuery = true)
    int recoverStaleProcessing(
            @Param("updatedAt") LocalDateTime updatedAt,
            @Param("availableAt") LocalDateTime availableAt,
            @Param("staleBefore") LocalDateTime staleBefore);

    /**
     * 이전 버전 인스턴스가 문서 활성화 없이 성공 처리한 수동 검수 보존 작업을 다시 실행 가능하게 연다.
     * 롤링 배포 중 구버전 저장 스케줄러가 새 수동 등록 작업을 선점하면 문서가 STORING에 남으므로,
     * 저장 문서의 현재 draft와 같은 작업만 대상으로 한다. 같은 작업을 새 버전이 다시 처리하면 활성화된다.
     * 재시도 가능 시각은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 애플리케이션 Clock(KST) 시각이다.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
                    update contract_storage_outbox outbox
                    set status = 'FAILED',
                        available_at = :availableAt,
                        updated_at = :updatedAt
                    where outbox.deleted_at is null
                      and outbox.status = 'SUCCEEDED'
                      and outbox.operation_type = 'PROMOTE_ARTIFACTS'
                      and outbox.attempt_public_id is null
                      and exists (
                          select 1
                          from contract_stored_documents stored
                          where stored.document_public_id = outbox.document_public_id
                            and stored.deleted_at is null
                            and stored.status = 'STORING'
                            and outbox.operation_key = 'PROMOTE:DRAFT:' || stored.document_public_id
                                || ':' || stored.draft_revision || ':' || stored.draft_checksum_sha256
                      )
                    """, nativeQuery = true)
    int reopenManualPromotionsLeftStoring(
            @Param("availableAt") LocalDateTime availableAt, @Param("updatedAt") LocalDateTime updatedAt);

    @Query("""
            select count(event)
            from ContractStorageOutboxEvent event
            where event.deletedAt is null
              and event.status in (
                  com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.PENDING,
                  com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.PROCESSING,
                  com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.FAILED
              )
            """)
    long countBacklog();

    @Query("""
            select min(event.createdAt)
            from ContractStorageOutboxEvent event
            where event.deletedAt is null
              and event.status in (
                  com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.PENDING,
                  com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.PROCESSING,
                  com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.FAILED
              )
            """)
    LocalDateTime findOldestBacklogCreatedAt();
}
