package com.landy.batch.auth.infra.batch.persistence;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.auth.domain.entity.RefreshToken;

/**
 * 만료된 refresh token 이력의 물리 삭제 조회다. 발급·회전·폐기 쿼리는 사용자 경로의 core 저장소가 소유하고, 이 정리만 배치가
 * 소유한다. 대상 컬럼은 사용자 경로도 쓰는 expires_at이라 core 매핑을 그대로 사용한다.
 */
public interface RefreshTokenHistoryCleanupRepository extends Repository<RefreshToken, Long> {

    /** 여러 EB instance가 동시에 정리해도 같은 만료 row를 기다리지 않도록 candidate를 SKIP LOCKED로 선점한다. */
    @Modifying
    @Query(value = """
            WITH expired_tokens AS (
                SELECT refresh_token_id
                FROM refresh_tokens
                WHERE expires_at <= :expiredBefore
                ORDER BY expires_at ASC, refresh_token_id ASC
                FOR UPDATE SKIP LOCKED
                LIMIT :batchSize
            )
            DELETE FROM refresh_tokens target
            USING expired_tokens candidate
            WHERE target.refresh_token_id = candidate.refresh_token_id
            """, nativeQuery = true)
    int hardDeleteExpiredTokenBatch(
            @Param("expiredBefore") LocalDateTime expiredBefore, @Param("batchSize") int batchSize);

    boolean existsByExpiresAtLessThanEqual(LocalDateTime expiredBefore);
}
