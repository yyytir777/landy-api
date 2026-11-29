package com.landy.contractocr.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrIdempotencyReceipt;

/** 멱등 영수증을 scope·사용자·키 해시로 잠그고, 만료 영수증을 정리 대상으로 찾는다. 조건은 사용자 경로와 같다. */
public interface ContractOcrIdempotencyReceiptRepository extends Repository<ContractOcrIdempotencyReceipt, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select receipt
            from ContractOcrIdempotencyReceipt receipt
            where receipt.scope = :scope
              and receipt.userId = :userId
              and receipt.idempotencyKeyHash = :keyHash
              and receipt.deletedAt is null
            """)
    Optional<ContractOcrIdempotencyReceipt> findCurrentForUpdate(
            @Param("scope") String scope, @Param("userId") Long userId, @Param("keyHash") String idempotencyKeyHash);

    /** UTC 만료 시각이 지난 영수증을 scope와 무관하게 오래된 순으로 찾는다. */
    @Query("""
            select receipt
            from ContractOcrIdempotencyReceipt receipt
            where receipt.deletedAt is null
              and receipt.expiresAt < :now
            order by receipt.expiresAt asc
            """)
    List<ContractOcrIdempotencyReceipt> findExpired(@Param("now") LocalDateTime now, Pageable pageable);

    ContractOcrIdempotencyReceipt saveAndFlush(ContractOcrIdempotencyReceipt receipt);

    void flush();
}
