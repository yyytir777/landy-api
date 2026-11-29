package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.landy.admin.domain.entity.AdminStoreSubscription;
import com.landy.admin.domain.entity.AdminSubscriptionSyncRequest;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminSubscriptionEnvironment;
import com.landy.admin.domain.type.AdminSubscriptionSyncState;
import com.landy.admin.infra.persistence.AdminStoreSubscriptionRepository;
import com.landy.admin.infra.persistence.AdminSubscriptionGrantRepository;
import com.landy.admin.infra.persistence.AdminSubscriptionSyncRequestRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.subscription.AdminSubscriptionAccessProperties;

/** core와 같이 지난 스토어 근거는 원천을 다시 확인할 수 있을 때만 확인 대기로 판정한다. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminSubscriptionReaderTest {

    private static final Instant NOW = Instant.parse("2026-10-06T00:00:00Z");
    private static final Long USER_ID = 1L;

    @Mock
    private AdminUserAccountRepository users;

    @Mock
    private AdminSubscriptionGrantRepository grants;

    @Mock
    private AdminStoreSubscriptionRepository stores;

    @Mock
    private AdminSubscriptionSyncRequestRepository requests;

    @Mock
    private AdminUserAccount user;

    @Mock
    private AdminStoreSubscription expiredStore;

    @Mock
    private AdminSubscriptionSyncRequest succeededSync;

    @ParameterizedTest
    @CsvSource({"true, UNKNOWN, VERIFICATION_REQUIRED", "false, FREE, VERIFIED"})
    void expiredStoreAccessAwaitsVerificationOnlyWhileTheProviderIsEnabled(
            boolean enabled, String tier, String verificationState) {
        given(user.getUserUuid()).willReturn(UUID.randomUUID());
        given(users.findByUserId(USER_ID)).willReturn(Optional.of(user));
        given(expiredStore.isGivesAccess()).willReturn(true);
        given(expiredStore.getEnvironment()).willReturn(AdminSubscriptionEnvironment.PRODUCTION);
        given(expiredStore.hasAccess(NOW)).willReturn(false);
        given(succeededSync.getEnvironment()).willReturn(AdminSubscriptionEnvironment.PRODUCTION);
        given(succeededSync.getState()).willReturn(AdminSubscriptionSyncState.SUCCEEDED);
        given(grants.findAllByUserIdOrderBySubscriptionGrantIdDesc(USER_ID)).willReturn(List.of());
        given(stores.findAllByUserIdOrderByStoreSubscriptionIdDesc(USER_ID)).willReturn(List.of(expiredStore));
        given(requests.findAllByUserIdOrderByEnvironmentAsc(USER_ID)).willReturn(List.of(succeededSync));
        AdminSubscriptionAccessProperties properties = new AdminSubscriptionAccessProperties();
        properties.setEnabled(enabled);

        var access = new AdminSubscriptionReader(
                        users, grants, stores, requests, properties, Clock.fixed(NOW, ZoneOffset.UTC))
                .read(USER_ID)
                .effectiveAccess();

        assertThat(access.tier()).isEqualTo(tier);
        assertThat(access.active()).isFalse();
        assertThat(access.verificationState()).isEqualTo(verificationState);
    }
}
