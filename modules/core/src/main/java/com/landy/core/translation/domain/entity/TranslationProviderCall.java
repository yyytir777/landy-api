package com.landy.core.translation.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "translation_provider_call")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TranslationProviderCall {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id")
    @Getter
    private UUID callId;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "leased_until")
    private Instant leasedUntil;

    public TranslationProviderCall(final Long accountId, final Instant startedAt, final Instant leasedUntil) {
        this.accountId = accountId;
        this.startedAt = startedAt;
        this.leasedUntil = leasedUntil;
    }
}
