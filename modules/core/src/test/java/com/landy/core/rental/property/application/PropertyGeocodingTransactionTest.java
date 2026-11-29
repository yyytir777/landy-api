package com.landy.core.rental.property.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.core.global.config.AsyncConfig;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.domain.event.PropertyGeocodingRequestedEvent;
import com.landy.core.rental.property.domain.vo.GeocodingResult;
import com.landy.core.rental.property.implementation.GeocodingClient;
import com.landy.core.rental.property.implementation.PropertyAppender;
import com.landy.core.rental.property.implementation.PropertyCoordinateWriter;
import com.landy.core.rental.property.implementation.PropertyUpdater;
import com.landy.core.rental.property.infra.PropertyGeocodingListener;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.support.CoreJpaTest;
import com.landy.usecases.rental.property.application.dto.CreatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;

@CoreJpaTest
@RecordApplicationEvents
@Import({
    PropertyAppender.class,
    PropertyUpdater.class,
    PropertyCoordinateWriter.class,
    PropertyGeocodingListener.class,
    AsyncConfig.class
})
class PropertyGeocodingTransactionTest {
    @Autowired
    PropertyAppender appender;

    @Autowired
    PropertyUpdater updater;

    @Autowired
    PropertyCoordinateWriter writer;

    @Autowired
    PropertyRepository properties;

    @Autowired
    PlatformTransactionManager transactions;

    @MockitoBean
    GeocodingClient geocoding;

    @Autowired
    ApplicationEvents applicationEvents;

    @Test
    void createCommitsBeforeGeocodingAndCoordinatesAreWrittenWithoutChangingPropertyData() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(geocoding.locate("서울")).thenAnswer(ignored -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(properties.findAll()).anyMatch(p -> "서울".equals(p.getAddress()));
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return GeocodingResult.success(37.5, 127);
        });
        var property = appender.append(1L, new CreatePropertyCommand("건물", "  서울  "));
        try {
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(properties
                            .findById(property.getPropertyId())
                            .orElseThrow()
                            .getLatitude())
                    .isNull();
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            var result = properties.findById(property.getPropertyId()).orElseThrow();
            assertThat(result.getLatitude()).isEqualTo(37.5);
            assertThat(result.getLongitude()).isEqualTo(127);
            assertThat(result.getName()).isEqualTo("건물");
            assertThat(result.getAddress()).isEqualTo("서울");
        });
    }

    @Test
    void rollbackAndMissingAddressDoNotCallGeocoding() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            appender.append(1L, new CreatePropertyCommand("rollback", "롤백 주소"));
            status.setRollbackOnly();
        });
        var empty = appender.append(1L, new CreatePropertyCommand("건물", "  "));
        updater.update(1L, empty.getPropertyId(), new UpdatePropertyCommand("이름 변경", null));
        verifyNoInteractions(geocoding);
    }

    @Test
    void addressUpdateClearsCoordinatesAndOldResponseCannotOverwriteNewAddress() throws Exception {
        var property = appender.append(1L, new CreatePropertyCommand("건물", null));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(geocoding.locate("서울")).thenAnswer(ignored -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return GeocodingResult.success(37.5, 127);
        });
        when(geocoding.locate("부산")).thenReturn(GeocodingResult.success(35.1, 129));
        updater.update(1L, property.getPropertyId(), new UpdatePropertyCommand("건물", "서울"));
        try {
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            updater.update(1L, property.getPropertyId(), new UpdatePropertyCommand("건물", "부산"));
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(properties
                                    .findById(property.getPropertyId())
                                    .orElseThrow()
                                    .getLatitude())
                            .isEqualTo(35.1));
        } finally {
            release.countDown();
        }
        // 동일한 조건부 저장 경로를 직접 호출해 늦은 응답의 폐기를 확정적으로 확인한다.
        writer.record(property.getPropertyId(), "서울", 37.5, 127);
        assertThat(properties.findById(property.getPropertyId()).orElseThrow().getLatitude())
                .isEqualTo(35.1);
        updater.update(1L, property.getPropertyId(), new UpdatePropertyCommand("건물", null, true));
        writer.record(property.getPropertyId(), "부산", 35.1, 129);
        var cleared = properties.findById(property.getPropertyId()).orElseThrow();
        assertThat(cleared.getLatitude()).isNull();
        assertThat(cleared.getLongitude()).isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"서울", "  서울  "})
    void unchangedAddressWithCoordinatesDoesNotRequestGeocoding(String address) {
        Property property = appender.append(1L, new CreatePropertyCommand("건물", null));
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> properties
                        .findById(property.getPropertyId())
                        .orElseThrow()
                        .replaceAddress("서울"));
        writer.record(property.getPropertyId(), "서울", 37.5, 127);

        updater.update(1L, property.getPropertyId(), new UpdatePropertyCommand("새 이름", address));

        assertThat(applicationEvents.stream(PropertyGeocodingRequestedEvent.class))
                .isEmpty();
        Property saved = properties.findById(property.getPropertyId()).orElseThrow();
        assertThat(saved.getName()).isEqualTo("새 이름");
        assertThat(saved.getAddress()).isEqualTo("서울");
        assertThat(saved.getLatitude()).isEqualTo(37.5);
        assertThat(saved.getLongitude()).isEqualTo(127);
    }

    @Test
    void missingCoordinatesAreRetriedAndAddressChangeClearsExistingCoordinatesOnFailure() throws Exception {
        var property = appender.append(1L, new CreatePropertyCommand("건물", null));
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> properties
                        .findById(property.getPropertyId())
                        .orElseThrow()
                        .replaceAddress("서울"));
        CountDownLatch retried = new CountDownLatch(1);
        when(geocoding.locate("서울")).thenAnswer(ignored -> {
            retried.countDown();
            return GeocodingResult.failed("NETWORK_ERROR");
        });
        updater.update(1L, property.getPropertyId(), new UpdatePropertyCommand("새 이름", null));
        assertThat(retried.await(5, TimeUnit.SECONDS)).isTrue();
        var unchangedAddress = properties.findById(property.getPropertyId()).orElseThrow();
        assertThat(unchangedAddress.getName()).isEqualTo("새 이름");
        assertThat(unchangedAddress.getLatitude()).isNull();
        assertThat(unchangedAddress.getLongitude()).isNull();
        writer.record(property.getPropertyId(), "서울", 37.5, 127);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(geocoding.locate("부산")).thenAnswer(ignored -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return GeocodingResult.failed("EMPTY_RESULT");
        });
        updater.update(1L, property.getPropertyId(), new UpdatePropertyCommand("새 이름", "부산"));
        try {
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            var changedAddress = properties.findById(property.getPropertyId()).orElseThrow();
            assertThat(changedAddress.getAddress()).isEqualTo("부산");
            assertThat(changedAddress.getLatitude()).isNull();
            assertThat(changedAddress.getLongitude()).isNull();
        } finally {
            release.countDown();
        }
    }

    @Test
    void lateResponseCannotOverwriteCoordinatesAlreadyStoredForSameAddress() {
        Property property = appender.append(1L, new CreatePropertyCommand("건물", null));
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> properties
                        .findById(property.getPropertyId())
                        .orElseThrow()
                        .replaceAddress("서울"));
        writer.record(property.getPropertyId(), "서울", 37.5, 127);

        writer.record(property.getPropertyId(), "서울", 35.1, 129);

        Property saved = properties.findById(property.getPropertyId()).orElseThrow();
        assertThat(saved.getLatitude()).isEqualTo(37.5);
        assertThat(saved.getLongitude()).isEqualTo(127);
    }

    @Test
    void deletedPropertyCannotReceiveCoordinates() {
        var property = appender.append(1L, new CreatePropertyCommand("건물", null));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var saved = properties.findById(property.getPropertyId()).orElseThrow();
            saved.replaceAddress("서울");
            saved.markDeleted(java.time.LocalDateTime.now());
        });
        writer.record(property.getPropertyId(), "서울", 37.5, 127);
        assertThat(properties.findById(property.getPropertyId()).orElseThrow().getLatitude())
                .isNull();
        verifyNoInteractions(geocoding);
    }
}
