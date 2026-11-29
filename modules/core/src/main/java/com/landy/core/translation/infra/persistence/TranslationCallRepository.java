package com.landy.core.translation.infra.persistence;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.landy.core.translation.domain.entity.TranslationProviderCall;

public interface TranslationCallRepository extends JpaRepository<TranslationProviderCall, UUID> {

    @Modifying
    @Query("delete from TranslationProviderCall c where c.startedAt <= :cutoff")
    void purgeBefore(Instant cutoff);

    interface Usage {
        long getAccountMinute();

        long getGlobalDay();

        long getInFlight();

        Instant getOldestAccountCall();
    }

    @Query(value = """
            SELECT COUNT(*) FILTER (WHERE account_id = :userId AND started_at > :minuteStart) AS "accountMinute",
                   COUNT(*) AS "globalDay",
                   COUNT(*) FILTER (WHERE leased_until > :now) AS "inFlight",
                   MIN(started_at) FILTER (WHERE account_id = :userId AND started_at > :minuteStart) AS "oldestAccountCall"
            FROM translation_provider_call
            """, nativeQuery = true)
    Usage usage(Long userId, Instant minuteStart, Instant now);

    @Modifying
    @Query("update TranslationProviderCall c set c.leasedUntil = null where c.callId = :id")
    void release(UUID id);
}
