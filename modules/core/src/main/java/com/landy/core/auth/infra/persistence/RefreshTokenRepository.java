package com.landy.core.auth.infra.persistence;

import java.time.LocalDateTime;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.auth.domain.entity.RefreshToken;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO refresh_tokens (
                user_id, token_value, expires_at, created_at, updated_at, deleted_at
            )
            VALUES (:userId, :tokenValue, :expiresAt, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, NULL)
            ON CONFLICT (token_value) WHERE deleted_at IS NULL DO UPDATE SET
                user_id = EXCLUDED.user_id,
                expires_at = EXCLUDED.expires_at,
                updated_at = CURRENT_TIMESTAMP
            """, nativeQuery = true)
    void upsertActiveToken(
            @Param("userId") Long userId,
            @Param("tokenValue") String tokenValue,
            @Param("expiresAt") LocalDateTime expiresAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r
            FROM RefreshToken r
            WHERE r.tokenValue = :tokenValue
                AND r.userId = :userId
                AND r.deletedAt IS NULL
            """)
    Optional<RefreshToken> findActiveForUpdate(@Param("tokenValue") String tokenValue, @Param("userId") Long userId);

    @Modifying
    @Query("""
            UPDATE RefreshToken r
            SET r.deletedAt = :deletedAt
            WHERE r.userId = :userId
                AND r.deletedAt IS NULL
            """)
    int softDeleteAllByUserId(@Param("userId") Long userId, @Param("deletedAt") LocalDateTime deletedAt);
}
