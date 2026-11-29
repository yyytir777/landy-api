package com.landy.contractocr.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrStorageOutboxEvent;
import com.landy.contractocr.domain.type.ContractOcrStorageOperationType;

/**
 * storage outbox의 두 파티션을 적재·선점한다.
 *
 * <p>{@code attempt_public_id IS NULL} 파티션(사용자·관리자 작업)의 선점·방치 회수·재개 SQL은 사용자 경로(core)와 같은 행을
 * 함께 처리하므로 조건·갱신 컬럼·시각 의미를 core와 글자까지 같게 둔다. {@code attempt_public_id IS NOT NULL} 파티션(이전 worker
 * 실행의 산출물 보존)은 contract-ocr만 선점한다. 선점은 여러 인스턴스가 같은 작업을 집지 않도록 FOR UPDATE SKIP LOCKED로 한다.
 */
public interface ContractOcrStorageOutboxRepository extends Repository<ContractOcrStorageOutboxEvent, Long> {

    Optional<ContractOcrStorageOutboxEvent> findByOperationKeyAndDeletedAtIsNull(String operationKey);

    List<ContractOcrStorageOutboxEvent> findAllByDocumentPublicIdAndOperationTypeAndDeletedAtIsNull(
            UUID documentPublicId, ContractOcrStorageOperationType operationType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select event
            from ContractOcrStorageOutboxEvent event
            where event.contractStorageOutboxId = :id
            """)
    Optional<ContractOcrStorageOutboxEvent> findByIdForUpdate(@Param("id") Long id);

    /** 실행 가능한 사용자·관리자 저장 작업을 생성 순으로 선점한다. 이전 worker 실행의 보존 작업은 제외한다. */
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
    List<ContractOcrStorageOutboxEvent> findReadyForUpdate(@Param("now") LocalDateTime now, Pageable pageable);

    /**
     * 처리 도중 프로세스 종료로 방치된 사용자·관리자 저장 작업을 재시도 가능한 FAILED 상태로 되돌린다. 재시도 가능 시각·선점 기준
     * 시각은 UTC 벽시계, 갱신 시각은 엔티티 감사와 같은 contract-ocr Clock(KST) 시각이다.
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
     * 이전 버전 인스턴스가 문서 활성화 없이 성공 처리한 수동 검수 보존 작업을 다시 실행 가능하게 연다. 보관 문서의 현재 draft와
     * 같은 작업만 대상으로 하며, 작업 키를 보관 문서 컬럼으로 다시 만들어 비교한다. 재시도 가능 시각은 UTC 벽시계, 갱신 시각은
     * 엔티티 감사와 같은 contract-ocr Clock(KST) 시각이다.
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

    /** 실행 가능한 이전 worker 실행의 보존 작업을 생성 순으로 선점한다. */
    @Query(value = """
                    select *
                    from contract_storage_outbox
                    where deleted_at is null
                      and attempt_public_id is not null
                      and status in ('PENDING', 'FAILED')
                      and available_at <= :now
                    order by created_at asc
                    for update skip locked
                    """, nativeQuery = true)
    List<ContractOcrStorageOutboxEvent> findReadyAttemptPromotionsForUpdate(
            @Param("now") LocalDateTime now, Pageable pageable);

    /**
     * 처리 도중 프로세스 종료로 방치된 이전 worker 실행의 보존 작업을 재시도 가능한 FAILED 상태로 되돌린다. 시각 의미는
     * {@link #recoverStaleProcessing}과 같다.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
                    update contract_storage_outbox
                    set status = 'FAILED',
                        available_at = :availableAt,
                        updated_at = :updatedAt
                    where deleted_at is null
                      and attempt_public_id is not null
                      and status = 'PROCESSING'
                      and last_attempted_at < :staleBefore
                    """, nativeQuery = true)
    int recoverStaleAttemptPromotions(
            @Param("updatedAt") LocalDateTime updatedAt,
            @Param("availableAt") LocalDateTime availableAt,
            @Param("staleBefore") LocalDateTime staleBefore);

    /** 두 파티션의 미완료(PENDING·PROCESSING·FAILED) 작업 수다. */
    @Query("""
            select count(event)
            from ContractOcrStorageOutboxEvent event
            where event.deletedAt is null
              and event.status in (
                  com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus.PENDING,
                  com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus.PROCESSING,
                  com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus.FAILED
              )
            """)
    long countBacklog();

    /** 두 파티션의 미완료 작업 중 가장 오래된 감사 생성 시각(KST)이다. */
    @Query("""
            select min(event.createdAt)
            from ContractOcrStorageOutboxEvent event
            where event.deletedAt is null
              and event.status in (
                  com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus.PENDING,
                  com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus.PROCESSING,
                  com.landy.contractocr.domain.type.ContractOcrStorageOutboxStatus.FAILED
              )
            """)
    LocalDateTime findOldestBacklogCreatedAt();

    ContractOcrStorageOutboxEvent save(ContractOcrStorageOutboxEvent event);
}
