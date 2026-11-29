package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.anyDouble;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.admin.application.dto.AdminPropertyGeocodingResponse;
import com.landy.admin.application.readmodel.AdminPropertyGeocodingCandidate;
import com.landy.admin.domain.vo.AdminGeocodingResult;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.geocoding.AdminGeocodingProperties;
import com.landy.admin.infra.geocoding.AdminNaverGeocodingClient;
import com.landy.admin.infra.persistence.AdminPropertyRepository;

class AdminPropertyGeocodingManagerTest {

    private final AdminPropertyRepository adminPropertyRepository = mock(AdminPropertyRepository.class);
    private final AdminNaverGeocodingClient adminNaverGeocodingClient = mock(AdminNaverGeocodingClient.class);
    private final AdminPropertyCoordinateWriter adminPropertyCoordinateWriter =
            mock(AdminPropertyCoordinateWriter.class);
    private final AdminGeocodingProperties properties = new AdminGeocodingProperties();
    private final AtomicLong nanos = new AtomicLong();
    private final List<Duration> sleeps = new ArrayList<>();

    private AdminPropertyGeocodingManager manager() {
        return new AdminPropertyGeocodingManager(
                adminPropertyRepository,
                adminNaverGeocodingClient,
                adminPropertyCoordinateWriter,
                properties,
                nanos::get,
                duration -> {
                    sleeps.add(duration);
                    nanos.addAndGet(duration.toNanos());
                });
    }

    private void candidates(long... ids) {
        when(adminPropertyRepository.findGeocodingCandidates())
                .thenReturn(java.util.Arrays.stream(ids)
                        .mapToObj(id -> new AdminPropertyGeocodingCandidate(id, "address-" + id))
                        .toList());
        when(adminNaverGeocodingClient.hasCredentials()).thenReturn(true);
    }

    @Test
    void emptyCandidatesNeedNoCredentialsOrNetwork() {
        when(adminPropertyRepository.findGeocodingCandidates()).thenReturn(List.of());
        AdminPropertyGeocodingResponse response = manager().geocode();
        assertThat(response.targetCount()).isZero();
        assertThat(response.attemptedCount()).isZero();
        assertThat(response.updatedCount()).isZero();
        assertThat(response.skippedCount()).isZero();
        assertThat(response.failedCount()).isZero();
        assertThat(response.failures()).isEmpty();
        assertThat(response.stopReason().name()).isEqualTo("EXHAUSTED");
        verifyNoInteractions(adminNaverGeocodingClient, adminPropertyCoordinateWriter);
    }

    @Test
    void countsUpdatesSkipsAndExpectedFailuresForEntireSnapshot() {
        candidates(2, 9, 25);
        when(adminNaverGeocodingClient.locate("address-2")).thenReturn(AdminGeocodingResult.success(37, 127));
        when(adminNaverGeocodingClient.locate("address-9")).thenReturn(AdminGeocodingResult.success(35, 129));
        when(adminNaverGeocodingClient.locate("address-25")).thenReturn(AdminGeocodingResult.failed("EMPTY_RESULT"));
        when(adminPropertyCoordinateWriter.record(2L, "address-2", 37, 127)).thenReturn(1);
        AdminPropertyGeocodingResponse response = manager().geocode();
        assertThat(response.targetCount()).isEqualTo(3);
        assertThat(response.attemptedCount()).isEqualTo(3);
        assertThat(response.updatedCount()).isEqualTo(1);
        assertThat(response.skippedCount()).isEqualTo(1);
        assertThat(response.failedCount()).isEqualTo(1);
        assertThat(response.failures()).singleElement().satisfies(failure -> {
            assertThat(failure.propertyId()).isEqualTo(25);
            assertThat(failure.reason()).isEqualTo("EMPTY_RESULT");
        });
        assertThat(response.stopReason().name()).isEqualTo("EXHAUSTED");
        verify(adminPropertyRepository).findGeocodingCandidates();
    }

    @Test
    void processesMoreThanTwentyCandidatesEvenAfterFifteenSeconds() {
        candidates(LongStream.rangeClosed(1, 25).toArray());
        when(adminNaverGeocodingClient.locate(anyString())).thenAnswer(invocation -> {
            nanos.addAndGet(Duration.ofSeconds(1).toNanos());
            return AdminGeocodingResult.success(37, 127);
        });
        when(adminPropertyCoordinateWriter.record(anyLong(), anyString(), anyDouble(), anyDouble()))
                .thenReturn(1);
        AdminPropertyGeocodingResponse response = manager().geocode();
        assertThat(response.targetCount()).isEqualTo(25);
        assertThat(response.attemptedCount()).isEqualTo(25);
        assertThat(response.updatedCount()).isEqualTo(25);
        assertThat(response.skippedCount()).isZero();
        assertThat(response.failedCount()).isZero();
        assertThat(response.stopReason().name()).isEqualTo("EXHAUSTED");
        assertThat(nanos.get()).isEqualTo(Duration.ofSeconds(25).toNanos());
        assertThat(sleeps).isEmpty();
        verify(adminPropertyRepository).findGeocodingCandidates();
    }

    @ParameterizedTest
    @ValueSource(strings = {"EMPTY_RESULT", "AMBIGUOUS_ADDRESS", "INVALID_COORDINATES"})
    void firstAddressFailureContinuesToNextCandidate(String reason) {
        candidates(8, 20);
        when(adminNaverGeocodingClient.locate("address-8")).thenReturn(AdminGeocodingResult.failed(reason));
        when(adminNaverGeocodingClient.locate("address-20")).thenReturn(AdminGeocodingResult.success(37, 127));
        when(adminPropertyCoordinateWriter.record(20L, "address-20", 37, 127)).thenReturn(1);
        AdminPropertyGeocodingResponse response = manager().geocode();
        assertThat(response.targetCount()).isEqualTo(2);
        assertThat(response.attemptedCount()).isEqualTo(2);
        assertThat(response.updatedCount()).isEqualTo(1);
        assertThat(response.failedCount()).isEqualTo(1);
        assertThat(response.failures().getFirst().propertyId()).isEqualTo(8);
        assertThat(response.failures().getFirst().reason()).isEqualTo(reason);
        assertThat(response.stopReason().name()).isEqualTo("EXHAUSTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"HTTP_ERROR", "NETWORK_ERROR", "PROVIDER_ERROR", "INVALID_RESPONSE"})
    void commonExternalFailuresStopWithUnattemptedCandidates(String reason) {
        candidates(8, 20);
        when(adminNaverGeocodingClient.locate("address-8")).thenReturn(AdminGeocodingResult.failed(reason));
        AdminPropertyGeocodingResponse response = manager().geocode();
        assertThat(response.targetCount()).isEqualTo(2);
        assertThat(response.attemptedCount()).isEqualTo(1);
        assertThat(response.updatedCount()).isZero();
        assertThat(response.skippedCount()).isZero();
        assertThat(response.failedCount()).isEqualTo(1);
        assertThat(response.failures().getFirst().propertyId()).isEqualTo(8);
        assertThat(response.failures().getFirst().reason()).isEqualTo(reason);
        assertThat(response.stopReason().name()).isEqualTo("EXTERNAL_ERROR");
        verify(adminNaverGeocodingClient, never()).locate("address-20");
        verifyNoInteractions(adminPropertyCoordinateWriter);
    }

    @Test
    void missingCredentialsFailBeforeAttemptingNonemptyCandidates() {
        candidates(8);
        when(adminNaverGeocodingClient.hasCredentials()).thenReturn(false);
        assertThatThrownBy(() -> manager().geocode())
                .isInstanceOfSatisfying(
                        AdminException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(AdminErrorCode.GEOCODING_UNAVAILABLE));
        verify(adminNaverGeocodingClient, never()).locate(anyString());
        verifyNoInteractions(adminPropertyCoordinateWriter);
    }

    @Test
    void spacesCallStartsInsteadOfCallEnds() {
        candidates(8, 20);
        List<Long> callStarts = new ArrayList<>();
        when(adminNaverGeocodingClient.locate(anyString())).thenAnswer(invocation -> {
            callStarts.add(nanos.get());
            nanos.addAndGet(Duration.ofMillis(200).toNanos());
            return AdminGeocodingResult.failed("EMPTY_RESULT");
        });
        AdminPropertyGeocodingResponse response = manager().geocode();
        assertThat(callStarts).containsExactly(0L, 500_000_000L);
        assertThat(sleeps).containsExactly(Duration.ofMillis(300));
        assertThat(response.attemptedCount()).isEqualTo(2);
        assertThat(response.stopReason().name()).isEqualTo("EXHAUSTED");
    }

    @Test
    void interruptedBeforeNextCallStopsEvenWhenNoWaitIsNeeded() {
        properties.setMinimumRequestInterval(Duration.ZERO);
        candidates(8, 20);
        when(adminNaverGeocodingClient.locate("address-8")).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return AdminGeocodingResult.success(37, 127);
        });
        try {
            assertThatThrownBy(() -> manager().geocode())
                    .isInstanceOfSatisfying(
                            AdminException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(AdminErrorCode.INTERNAL_ERROR));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(adminNaverGeocodingClient, never()).locate("address-20");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void interruptedWaitRestoresFlagAndThrowsWithoutStartingNextCall() {
        candidates(8, 20);
        when(adminNaverGeocodingClient.locate("address-8")).thenReturn(AdminGeocodingResult.success(37, 127));
        AdminPropertyGeocodingManager manager = new AdminPropertyGeocodingManager(
                adminPropertyRepository,
                adminNaverGeocodingClient,
                adminPropertyCoordinateWriter,
                properties,
                nanos::get,
                duration -> {
                    throw new InterruptedException("interrupted");
                });
        try {
            assertThatThrownBy(manager::geocode)
                    .isInstanceOfSatisfying(
                            AdminException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(AdminErrorCode.INTERNAL_ERROR));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(adminNaverGeocodingClient, never()).locate("address-20");
        } finally {
            Thread.interrupted();
        }
    }
}
