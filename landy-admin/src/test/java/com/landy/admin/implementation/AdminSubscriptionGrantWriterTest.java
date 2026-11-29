package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.domain.entity.AdminSubscriptionGrant;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminSubscriptionGrantRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

@ExtendWith(MockitoExtension.class)
class AdminSubscriptionGrantWriterTest {

    private static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");

    @Mock
    private AdminUserAccountRepository users;

    @Mock
    private AdminSubscriptionGrantRepository grants;

    @Mock
    private AdminUserAccount user;

    @Test
    void userLockPrecedesGrantAndRetryDoesNotReissueRevokedGrant() {
        AdminSubscriptionGrant grant =
                AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, NOW.plusSeconds(60), false, "지원", "k");
        grant.revokeByAdmin(9L, "회수", NOW.plusSeconds(1));
        when(users.lockActive(1L)).thenReturn(Optional.of(user));
        when(grants.findByUserIdAndRequestKey(1L, "k")).thenReturn(Optional.of(grant));

        var result = writer().grant(1L, 9L, false, NOW.plusSeconds(60), " 지원 ", "k");

        InOrder order = inOrder(users, grants);
        order.verify(users).lockActive(1L);
        order.verify(grants).findByUserIdAndRequestKey(1L, "k");
        assertThat(result.active()).isFalse();
        assertThat(result.revokeReason()).isEqualTo("회수");
        verify(grants, never()).save(any());
    }

    @Test
    void sameKeyWithDifferentPayloadOrActorIsConflict() {
        when(users.lockActive(1L)).thenReturn(Optional.of(user));
        when(grants.findByUserIdAndRequestKey(1L, "k"))
                .thenReturn(Optional.of(AdminSubscriptionGrant.byAdmin(1L, 9L, NOW, null, true, "지원", "k")));

        assertError(
                () -> writer().grant(1L, 10L, true, null, "지원", "k"), AdminErrorCode.SUBSCRIPTION_IDEMPOTENCY_CONFLICT);
        assertError(
                () -> writer().grant(1L, 9L, false, NOW.plusSeconds(60), "지원", "k"),
                AdminErrorCode.SUBSCRIPTION_IDEMPOTENCY_CONFLICT);
        verify(grants, never()).save(any());
    }

    @Test
    void deletedUserCannotReceiveGrantOrRevokeAnotherAccountGrant() {
        when(users.lockActive(1L)).thenReturn(Optional.empty());
        assertError(() -> writer().grant(1L, 9L, true, null, "지원", "k"), AdminErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(grants);
    }

    @Test
    void invalidPeriodAndMissingKeyAreRejected() {
        when(users.lockActive(1L)).thenReturn(Optional.of(user));
        when(grants.findByUserIdAndRequestKey(1L, "k")).thenReturn(Optional.empty());
        assertError(() -> writer().grant(1L, 9L, false, NOW, "지원", "k"), AdminErrorCode.SUBSCRIPTION_GRANT_INVALID);
        assertError(() -> writer().grant(1L, 9L, true, null, "지원", " "), AdminErrorCode.INVALID_REQUEST);
        verify(grants, never()).save(any());
    }

    @Test
    void revokeIsRestrictedToSelectedUsersGrant() {
        when(users.lockActive(1L)).thenReturn(Optional.of(user));
        when(grants.findByUserIdAndSubscriptionGrantIdAndDeletedAtIsNull(1L, 5L))
                .thenReturn(Optional.empty());
        assertError(() -> writer().revoke(1L, 5L, 9L, "회수"), AdminErrorCode.SUBSCRIPTION_GRANT_NOT_FOUND);
        verify(grants).findByUserIdAndSubscriptionGrantIdAndDeletedAtIsNull(1L, 5L);
    }

    private AdminSubscriptionGrantWriter writer() {
        return new AdminSubscriptionGrantWriter(users, grants, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));
    }

    private static void assertError(Runnable work, AdminErrorCode code) {
        assertThatThrownBy(work::run)
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(code);
    }
}
