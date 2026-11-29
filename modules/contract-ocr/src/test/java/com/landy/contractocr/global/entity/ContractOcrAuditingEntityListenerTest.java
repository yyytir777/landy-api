package com.landy.contractocr.global.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

/** contract-ocr 감사 시각은 core Spring Data auditing과 같은 의미로 contract-ocr Clock 시각을 채운다. */
class ContractOcrAuditingEntityListenerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 1, 9, 30);

    private final ContractOcrAuditingEntityListener listener =
            new ContractOcrAuditingEntityListener(Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL));

    @Test
    void persistKeepsAnExistingCreatedAt() {
        var entity = new AuditedEntity();
        entity.auditPersist(NOW.minusDays(1));

        listener.touchForPersist(entity);

        assertThat(entity.getCreatedAt()).isEqualTo(NOW.minusDays(1));
        assertThat(entity.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void ignoresEntitiesWithoutAuditTimes() {
        Object entity = new Object();

        listener.touchForPersist(entity);
        listener.touchForUpdate(entity);
    }

    private static final class AuditedEntity extends ContractOcrBaseEntity {}
}
