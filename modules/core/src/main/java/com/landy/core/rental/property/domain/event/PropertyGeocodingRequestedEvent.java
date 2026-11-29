package com.landy.core.rental.property.domain.event;

/** 커밋된 건물의 주소 스냅샷. 결과 저장 시 현재 주소와 대조한다. */
public record PropertyGeocodingRequestedEvent(Long propertyId, String address) {}
