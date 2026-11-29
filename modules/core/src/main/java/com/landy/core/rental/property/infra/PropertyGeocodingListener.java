package com.landy.core.rental.property.infra;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.property.domain.event.PropertyGeocodingRequestedEvent;
import com.landy.core.rental.property.implementation.GeocodingClient;
import com.landy.core.rental.property.implementation.PropertyCoordinateWriter;

/** 건물 저장 커밋 후 별도 스레드에서 조회하며, 외부 호출 중에는 트랜잭션을 열지 않는다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class PropertyGeocodingListener {
    private final GeocodingClient geocoding;
    private final PropertyCoordinateWriter coordinateWriter;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handle(PropertyGeocodingRequestedEvent event) {
        try {
            var result = geocoding.locate(event.address());
            if (result.failure() == null) {
                coordinateWriter.record(event.propertyId(), event.address(), result.latitude(), result.longitude());
            }
        } catch (RuntimeException failure) {
            // 예외 원문과 이벤트 주소는 로그에 남기지 않는다. 실패해도 건물 저장은 이미 커밋되었다.
            log.warn(
                    "Property geocoding failed: propertyId={}, type={}",
                    event.propertyId(),
                    failure.getClass().getSimpleName());
        }
    }
}
