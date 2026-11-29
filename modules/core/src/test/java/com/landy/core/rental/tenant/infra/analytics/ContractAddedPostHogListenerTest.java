package com.landy.core.rental.tenant.infra.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogInterface;

import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.type.BillingCycle;

@ExtendWith(MockitoExtension.class)
class ContractAddedPostHogListenerTest {

    @Mock
    private PostHogInterface postHog;

    @InjectMocks
    private ContractAddedPostHogListener listener;

    @ParameterizedTest
    @CsvSource({"MONTHLY, monthly", "ONE_TIME, one_time"})
    void capturesContractAddedForLandlordWithOnlyApprovedProperties(BillingCycle cycle, String expectedCycle) {
        listener.handle(new ContractAddedEvent(10L, 20L, 30L, 40L, cycle, 499_999L));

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
        listener.handle(new ContractAddedEvent(10L, 20L, 30L, 40L, BillingCycle.MONTHLY, rentPrice));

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
                .isThrownBy(() ->
                        listener.handle(new ContractAddedEvent(10L, 20L, 30L, 40L, BillingCycle.MONTHLY, 500_000L)));

        verify(postHog).capture(eq("20"), eq("contract_added"), any(PostHogCaptureOptions.class));
    }
}
