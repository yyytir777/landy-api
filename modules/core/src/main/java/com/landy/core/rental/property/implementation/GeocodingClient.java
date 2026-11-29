package com.landy.core.rental.property.implementation;

import com.landy.core.rental.property.domain.vo.GeocodingResult;

/** 집수리 업체 지도의 기준점을 저장 주소로 조회하는 외부 지오코딩 경계다. */
public interface GeocodingClient {

    /** 주소를 단일 좌표로 확인하며 외부 실패나 모호한 결과에는 좌표를 반환하지 않는다. */
    GeocodingResult locate(String address);
}
