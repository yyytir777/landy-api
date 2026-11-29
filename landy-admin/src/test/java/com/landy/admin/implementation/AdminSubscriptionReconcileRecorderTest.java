package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminSubscriptionSyncRequest;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminSubscriptionEnvironment;
import com.landy.admin.domain.type.AdminSubscriptionSyncState;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminSubscriptionSyncRequestRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.subscription.AdminSubscriptionAccessProperties;

/** 심사 allowlist를 다시 허용해도 탈퇴·금지 환경을 되살리지 않으며 사용자 잠금 뒤 자기 coordinator만 재개한다. */
@ExtendWith(MockitoExtension.class)
class AdminSubscriptionReconcileRecorderTest {
    private static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");
    private static final UUID USER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Mock
    private AdminUserAccountRepository users;

    @Mock
    private AdminSubscriptionSyncRequestRepository requests;

    @Mock
    private AdminUserAccount user;

    @Test
    void currentlyAllowedActiveAccountReopensItsPreviouslyStoppedEnvironment() {
        AdminSubscriptionAccessProperties properties = new AdminSubscriptionAccessProperties();
        properties.setSandboxReviewUserUuids(Set.of(USER_UUID));
        AdminSubscriptionSyncRequest request =
                AdminSubscriptionSyncRequest.pending(1L, AdminSubscriptionEnvironment.SANDBOX, NOW.minusSeconds(3600));
        ReflectionTestUtils.setField(request, "state", AdminSubscriptionSyncState.STOPPED);
        ReflectionTestUtils.setField(request, "attempts", 8);
        when(users.lockActive(1L)).thenReturn(Optional.of(user));
        when(user.getUserUuid()).thenReturn(USER_UUID);
        when(requests.lockByUserAndEnvironment(1L, AdminSubscriptionEnvironment.SANDBOX))
                .thenReturn(Optional.of(request));

        var result = recorder(properties).request(1L, AdminSubscriptionEnvironment.SANDBOX);

        assertThat(result.state()).isEqualTo(AdminSubscriptionSyncState.PENDING);
        assertThat(result.requestedGeneration()).isEqualTo(2);
        assertThat(result.nextAttemptAt()).isEqualTo(NOW);
        assertThat(result.attempts()).isZero();
        InOrder order = inOrder(users, requests);
        order.verify(users).lockActive(1L);
        order.verify(requests).lockByUserAndEnvironment(1L, AdminSubscriptionEnvironment.SANDBOX);
        order.verifyNoMoreInteractions();
    }

    @Test
    void unallowedEnvironmentIsRejectedBeforeCoordinatorIsReadOrReopened() {
        when(users.lockActive(1L)).thenReturn(Optional.of(user));
        when(user.getUserUuid()).thenReturn(USER_UUID);

        assertThatThrownBy(() -> recorder(new AdminSubscriptionAccessProperties())
                        .request(1L, AdminSubscriptionEnvironment.SANDBOX))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.SUBSCRIPTION_ENVIRONMENT_NOT_ALLOWED);
        verifyNoInteractions(requests);
    }

    @Test
    void withdrawnAccountCannotReopenEvenAnAllowedEnvironment() {
        when(users.lockActive(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> recorder(new AdminSubscriptionAccessProperties())
                        .request(1L, AdminSubscriptionEnvironment.PRODUCTION))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(requests, user);
    }

    private AdminSubscriptionReconcileRecorder recorder(AdminSubscriptionAccessProperties properties) {
        return new AdminSubscriptionReconcileRecorder(
                users, requests, properties, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));
    }
}
