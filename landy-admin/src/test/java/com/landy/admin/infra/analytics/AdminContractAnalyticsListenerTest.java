package com.landy.admin.infra.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import com.landy.admin.domain.event.AdminContractAddedEvent;
import com.landy.admin.domain.event.AdminContractDeletedEvent;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.implementation.AdminTenantCountReader;

/**
 * 관리자가 등록·삭제한 계약의 분석 이벤트가 사용자 앱 등록과 같은 이름·허용 속성·금액 구간으로 나가고, 실패가 리스너 밖으로 새지
 * 않는지 확인한다.
 */
class AdminContractAnalyticsListenerTest {

    private final PostHogInterface postHog = mock(PostHogInterface.class);
    private final AdminTenantCountReader tenantCountReader = mock(AdminTenantCountReader.class);
    private final AdminContractAddedPostHogListener contractAdded = new AdminContractAddedPostHogListener(postHog);
    private final AdminTenantCountPostHogListener tenantCount =
            new AdminTenantCountPostHogListener(tenantCountReader, postHog);

    @ParameterizedTest
    @CsvSource({"MONTHLY, monthly", "ONE_TIME, one_time"})
    void capturesContractAddedForLandlordWithOnlyApprovedProperties(
            AdminRentChargeFrequency cycle, String expectedCycle) {
        contractAdded.handle(new AdminContractAddedEvent(10L, 20L, 30L, 40L, cycle, 499_999L));

        ArgumentCaptor<PostHogCaptureOptions> options = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("20"), eq("contract_added"), options.capture());
        // 정확한 허용 목록을 비교해 이름·연락처·호실명·원 단위 임대료가 추가되지 않게 한다.
        assertThat(options.getValue().getProperties())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "tenant_id",
                        10L,
                        "property_id",
                        30L,
                        "room_id",
                        40L,
                        "has_tenant",
                        true,
                        "payment_cycle",
                        expectedCycle,
                        "rent_amount_bucket",
                        "30_50",
                        "source",
                        "server",
                        "$geoip_disable",
                        true));
        assertThat(options.getValue().getUserProperties()).isNull();
        assertThat(options.getValue().getUserPropertiesSetOnce()).isNull();
        verifyNoMoreInteractions(postHog);
    }

    @ParameterizedTest
    @CsvSource({
        "0, 0_30",
        "299999, 0_30",
        "300000, 30_50",
        "499999, 30_50",
        "500000, 50_70",
        "699999, 50_70",
        "700000, 70_100",
        "999999, 70_100",
        "1000000, 100_150",
        "1499999, 100_150",
        "1500000, 150_200",
        "1999999, 150_200",
        "2000000, 200_plus",
        "9223372036854775807, 200_plus"
    })
    void preservesExistingRentBucketBoundaries(long rentPrice, String expectedBucket) {
        contractAdded.handle(
                new AdminContractAddedEvent(10L, 20L, 30L, 40L, AdminRentChargeFrequency.MONTHLY, rentPrice));

        ArgumentCaptor<PostHogCaptureOptions> options = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("20"), eq("contract_added"), options.capture());
        assertThat(options.getValue().getProperties()).containsEntry("rent_amount_bucket", expectedBucket);
    }

    @Test
    void isolatesSdkCaptureFailure() {
        doThrow(new IllegalStateException("capture failed"))
                .when(postHog)
                .capture(eq("20"), eq("contract_added"), any(PostHogCaptureOptions.class));

        assertThatNoException()
                .isThrownBy(() -> contractAdded.handle(
                        new AdminContractAddedEvent(10L, 20L, 30L, 40L, AdminRentChargeFrequency.MONTHLY, 500_000L)));
    }

    static Stream<Arguments> synchronizationTriggers() {
        return Stream.of(
                Arguments.of("registration", (Consumer<AdminTenantCountPostHogListener>)
                        listener -> listener.onContractAdded(new AdminContractAddedEvent(
                                10L, 20L, 30L, 40L, AdminRentChargeFrequency.MONTHLY, 500_000L))),
                Arguments.of("deletion", (Consumer<AdminTenantCountPostHogListener>)
                        listener -> listener.onContractDeleted(new AdminContractDeletedEvent(10L, 20L))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("synchronizationTriggers")
    void synchronizesOnlyTheOwnersIdAndNumericCount(
            String trigger, Consumer<AdminTenantCountPostHogListener> dispatch) {
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.of(3L));

        dispatch.accept(tenantCount);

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
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.of(0L));

        tenantCount.onContractDeleted(new AdminContractDeletedEvent(10L, 20L));

        ArgumentCaptor<PostHogCaptureOptions> options = ArgumentCaptor.forClass(PostHogCaptureOptions.class);
        verify(postHog).capture(eq("20"), eq("$set"), options.capture());
        assertThat(options.getValue().getUserProperties()).containsEntry("tenant_count", 0L);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("synchronizationTriggers")
    void deletedAccountsAndFailedCountsSendNothing(String trigger, Consumer<AdminTenantCountPostHogListener> dispatch) {
        given(tenantCountReader.findRegisteredTenantCount(20L)).willReturn(Optional.empty());
        dispatch.accept(tenantCount);

        given(tenantCountReader.findRegisteredTenantCount(20L)).willThrow(new IllegalStateException("query failed"));
        assertThatNoException().isThrownBy(() -> dispatch.accept(tenantCount));

        verifyNoInteractions(postHog);
    }
}
