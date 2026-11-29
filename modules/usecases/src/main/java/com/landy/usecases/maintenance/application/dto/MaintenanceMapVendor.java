package com.landy.usecases.maintenance.application.dto;

import java.util.List;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;

/**
 * 지도 마커 한 개. 주소·서비스 지역·거리는 담지 않는다. 지도에서는 핀 위치가 곧 거리이며,
 * 상세는 핀 클릭 시 {@code GET /v1/maintenance-vendors/{vendorId}}로 받는다.
 * sourceLocationLabel은 업체 소재 동네이고 서비스 제공 가능 지역이 아니다.
 */
public record MaintenanceMapVendor(
        Long vendorId,
        String name,
        Double latitude,
        Double longitude,
        List<ExternalMaintenanceCategory> categories,
        String sourceLocationLabel) {

    public static MaintenanceMapVendor of(
            Long vendorId,
            String name,
            Double latitude,
            Double longitude,
            List<ExternalMaintenanceCategory> categories,
            String sourceLocationLabel) {
        return new MaintenanceMapVendor(vendorId, name, latitude, longitude, categories, sourceLocationLabel);
    }
}
