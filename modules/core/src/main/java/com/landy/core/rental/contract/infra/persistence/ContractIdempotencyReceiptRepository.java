package com.landy.core.rental.contract.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractIdempotencyReceipt;

/**
 * idempotency receipt를 scope와 key hash 기준으로 조회한다.
 */
@Repository
public interface ContractIdempotencyReceiptRepository extends JpaRepository<ContractIdempotencyReceipt, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select receipt
            from ContractIdempotencyReceipt receipt
            where receipt.scope = :scope
              and receipt.userId = :userId
              and receipt.idempotencyKeyHash = :keyHash
              and receipt.deletedAt is null
            """)
    Optional<ContractIdempotencyReceipt> findCurrentForUpdate(
            @Param("scope") String scope, @Param("userId") Long userId, @Param("keyHash") String idempotencyKeyHash);

    @Query("""
            select receipt
            from ContractIdempotencyReceipt receipt
            where receipt.deletedAt is null
              and receipt.expiresAt < :now
            order by receipt.expiresAt asc
            """)
    List<ContractIdempotencyReceipt> findExpired(@Param("now") LocalDateTime now, Pageable pageable);
}
