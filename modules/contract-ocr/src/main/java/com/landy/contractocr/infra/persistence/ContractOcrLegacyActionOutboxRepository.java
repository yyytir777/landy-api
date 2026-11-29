package com.landy.contractocr.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrLegacyActionOutboxEvent;

/** 이전 worker 결과의 후속 액션을 적재·선점하는 저장소다. */
public interface ContractOcrLegacyActionOutboxRepository
        extends JpaRepository<ContractOcrLegacyActionOutboxEvent, Long> {

    Optional<ContractOcrLegacyActionOutboxEvent> findByOperationKeyAndDeletedAtIsNull(String operationKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select event
            from ContractOcrLegacyActionOutboxEvent event
            where event.contractActionOutboxId = :id
            """)
    Optional<ContractOcrLegacyActionOutboxEvent> findByIdForUpdate(@Param("id") Long id);

    /** 여러 인스턴스가 같은 액션을 선점하지 않도록 실행 가능한 작업을 FOR UPDATE SKIP LOCKED로 조회한다. */
    @Query(value = """
                    select *
                    from contract_ocr_action_outbox
                    where deleted_at is null
                      and status in ('PENDING', 'FAILED')
                      and available_at <= :now
                    order by created_at asc
                    for update skip locked
                    """, nativeQuery = true)
    List<ContractOcrLegacyActionOutboxEvent> findReadyForUpdate(@Param("now") LocalDateTime now, Pageable pageable);

    /**
     * 실행 중 프로세스 종료로 방치된 작업을 다시 선점할 수 있게 한다. 재시도 가능 시각·선점 기준 시각은 UTC 벽시계, 갱신 시각은
     * 엔티티 감사와 같은 contract-ocr Clock(KST) 시각이다.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
                    update contract_ocr_action_outbox
                    set status = 'FAILED',
                        available_at = :availableAt,
                        updated_at = :updatedAt
                    where deleted_at is null
                      and status = 'PROCESSING'
                      and last_attempted_at < :staleBefore
                    """, nativeQuery = true)
    int recoverStaleProcessing(
            @Param("updatedAt") LocalDateTime updatedAt,
            @Param("availableAt") LocalDateTime availableAt,
            @Param("staleBefore") LocalDateTime staleBefore);
}
