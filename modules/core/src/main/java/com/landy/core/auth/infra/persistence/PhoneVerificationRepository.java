package com.landy.core.auth.infra.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.auth.domain.entity.PhoneVerification;

@Repository
public interface PhoneVerificationRepository extends JpaRepository<PhoneVerification, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT p
            FROM PhoneVerification p
            WHERE p.userId = :userId
                AND p.deletedAt IS NULL
            """)
    Optional<PhoneVerification> findActiveByUserId(@Param("userId") Long userId);
}
