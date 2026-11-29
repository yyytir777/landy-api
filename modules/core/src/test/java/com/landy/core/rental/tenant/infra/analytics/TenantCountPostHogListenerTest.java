package com.landy.core.rental.tenant.infra.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import com.landy.core.auth.domain.event.UserLoggedInEvent;
import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.event.ContractDeletedEvent;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.implementation.TenantCountReader;
import com.landy.core.user.domain.event.UserProfileLoadedEvent;

@ExtendWith(MockitoExtension.class)
class TenantCountPostHogListenerTest {

    @Mock
    private TenantCountReader tenantCountReader;

    @Mock
    private PostHogInterface postHog;

    @InjectMocks
    private TenantCountPostHogListener listener;

    static Stream<Arguments> synchronizationTriggers() {
        return Stream.of(
                Arguments.of("login", (Consumer<TenantCountPostHogListener>)
                        l -> l.onUserLoggedIn(new UserLoggedInEvent(20L))),
                Arguments.of("profile", (Consumer<TenantCountPostHogListener>)
                        l -> l.onUserProfileLoaded(new UserProfileLoadedEvent(20L))),
                Arguments.of("registration", (Consumer<TenantCountPostHogListener>) l ->
                        l.onContractAdded(new ContractAddedEvent(10L, 20L, 30L, 40L, BillingCycle.MONTHLY, 500_000L))),
                Arguments.of("deletion", (Consumer<TenantCountPostHogListener>)
                        l -> l.onContractDeleted(new ContractDeletedEvent(10L, 20L))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("synchronizationTriggers")
    void synchronizesOnlyTheOwnersIdAndNumericCount(String trigger, Consumer<TenantCountPostHogListener> dispatch) {
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.of(3L));

        dispatch.accept(listener);

        ArgumentCaptor<PostHogCaptureOptions> options = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("20"), eq("$set"), options.capture());
        assertThat(options.getValue().getUserProperties())
                .containsExactlyInAnyOrderEntriesOf(Map.of("user_id", "20", "tenant_count", 3L));
        assertThat(options.getValue().getProperties())
                .containsExactlyInAnyOrderEntriesOf(Map.of("source", "server", "$geoip_disable", true));
        assertThat(options.getValue().getUserPropertiesSetOnce()).isNull();
        verifyNoMoreInteractions(postHog);
    }

    @Test
    void lastDeletionSendsZeroInsteadOfSkippingTheCount() {
        // 마지막 세입자를 삭제하면 0을 반영한다(docs/DOMAIN.md). 0을 "값 없음"으로 보고 건너뛰면 안 된다.
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.of(0L));

        listener.onContractDeleted(new ContractDeletedEvent(10L, 20L));

        ArgumentCaptor<PostHogCaptureOptions> options = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("20"), eq("$set"), options.capture());
        assertThat(options.getValue().getUserProperties()).containsEntry("tenant_count", 0L);
    }

    @Test
    void failedCountQueryDoesNotSendAFalseZeroOrEscapeTheListener() {
        given(tenantCountReader.findRegisteredTenantCount(20L)).willThrow(new IllegalStateException("query failed"));

        assertThatNoException().isThrownBy(() -> listener.onUserLoggedIn(new UserLoggedInEvent(20L)));

        verifyNoInteractions(postHog);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("synchronizationTriggers")
    void queuedTriggersDoNotOverwriteTheCountAfterAccountDeletion(
            String trigger, Consumer<TenantCountPostHogListener> dispatch) {
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.empty());

        dispatch.accept(listener);

        verifyNoInteractions(postHog);
    }

    @Test
    void sdkFailureDoesNotEscapeTheListener() {
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.of(3L));
        doThrow(new IllegalStateException("capture failed"))
                .when(postHog)
                .capture(eq("20"), eq("$set"), any(PostHogCaptureOptions.class));

        assertThatNoException().isThrownBy(() -> listener.onUserLoggedIn(new UserLoggedInEvent(20L)));
    }
}
