package com.landy.core.rental.property.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.infra.persistence.PropertyRepository;

/** 외부 호출이 끝난 뒤 좌표 컬럼만 짧은 트랜잭션으로 기록한다. */
@Component
@RequiredArgsConstructor
public class PropertyCoordinateWriter {
    private final PropertyRepository properties;
    private final Clock clock;

    @Transactional
    public void record(Long propertyId, String address, double latitude, double longitude) {
        // 주소 변경·삭제가 먼저 반영됐다면 UPDATE 0건으로 늦은 결과를 버린다.
        properties.updateCoordinatesIfAddressMatches(
                propertyId, address, latitude, longitude, LocalDateTime.now(clock));
    }
}
