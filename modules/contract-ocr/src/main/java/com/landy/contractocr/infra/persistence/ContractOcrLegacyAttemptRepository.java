package com.landy.contractocr.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;

/** 배포 전에 시작한 attempt의 조회·잠금과 만료 attempt 탐색을 담당한다. */
public interface ContractOcrLegacyAttemptRepository extends JpaRepository<ContractOcrLegacyAttempt, Long> {

    Optional<ContractOcrLegacyAttempt> findByAttemptPublicIdAndDeletedAtIsNull(UUID attemptPublicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select attempt
            from ContractOcrLegacyAttempt attempt
            where attempt.attemptPublicId = :attemptPublicId
              and attempt.deletedAt is null
            """)
    Optional<ContractOcrLegacyAttempt> findByAttemptPublicIdForUpdate(@Param("attemptPublicId") UUID attemptPublicId);

    /** 여러 인스턴스가 같은 만료 attempt를 회수하지 않도록 FOR UPDATE SKIP LOCKED로 선점한다. */
    @Query(value = """
                    select *
                    from contract_ocr_attempts
                    where deleted_at is null
                      and status in ('QUEUED', 'DISPATCHED', 'PROCESSING')
                      and deadline_at < :now
                    order by deadline_at asc
                    for update skip locked
                    """, nativeQuery = true)
    List<ContractOcrLegacyAttempt> findExpiredForUpdate(@Param("now") LocalDateTime now, Pageable pageable);
}
