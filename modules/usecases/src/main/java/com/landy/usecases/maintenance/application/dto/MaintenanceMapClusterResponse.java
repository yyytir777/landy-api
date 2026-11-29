package com.landy.usecases.maintenance.application.dto;

import java.util.List;

import com.landy.usecases.maintenance.application.type.MaintenanceMapMarkerType;

/** totalCount는 마커 제한 전 화면 안 업체 수이며, count는 각 마커가 나타내는 업체 수다. */
public record MaintenanceMapClusterResponse(List<Marker> items, long totalCount, boolean truncated) {

    /** VENDOR는 vendor만, CLUSTER는 clusterId와 bounds만 제공한다. */
    public record Marker(
            MaintenanceMapMarkerType type,
            double latitude,
            double longitude,
            long count,
            MaintenanceMapVendor vendor,
            String clusterId,
            Bounds bounds) {}

    /** 격자 전체가 아닌 이번 조회에 포함된 업체들의 경계다. 같은 좌표이면 두 꼭짓점이 같을 수 있다. */
    public record Bounds(double swLat, double swLng, double neLat, double neLng) {}
}
