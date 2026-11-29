package com.landy.admin.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

class AdminSubscriptionGrantTest {

    private static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");

    @Test
    void accessIncludesStartButExcludesExpiryAndRevocationKeepsOriginalAudit() {
        AdminSubscriptionGrant grant =
                AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, NOW.plusSeconds(60), false, "지원", "k");

        assertThat(grant.isActiveAt(NOW.minusNanos(1))).isFalse();
        assertThat(grant.isActiveAt(NOW)).isTrue();
        assertThat(grant.isActiveAt(NOW.plusSeconds(60))).isFalse();
        grant.revokeByAdmin(9L, "최초 회수", NOW.plusSeconds(10));
        grant.revokeByAdmin(10L, "반복 회수", NOW.plusSeconds(20));

        assertThat(grant.isActiveAt(NOW.plusSeconds(30))).isFalse();
        assertThat(grant.getRevokedByAdminId()).isEqualTo(9L);
        assertThat(grant.getRevokeReason()).isEqualTo("최초 회수");
        assertThat(grant.getRevokedAt()).isEqualTo(NOW.plusSeconds(10));
        assertThat(grant.getReason()).isEqualTo("지원");
    }

    @Test
    void permanentIsExplicitAndDeletedGrantDoesNotGiveAccess() {
        AdminSubscriptionGrant grant = AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, null, true, "지원", "k");
        assertThat(grant.isActiveAt(NOW.plusSeconds(10000))).isTrue();
        grant.markDeleted(LocalDateTime.of(2026, 10, 6, 9, 0));
        assertThat(grant.isActiveAt(NOW)).isFalse();

        assertThatThrownBy(() -> AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, null, false, "지원", "k"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, NOW, false, "지원", "k"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, NOW.plusSeconds(60), true, "지원", "k"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
