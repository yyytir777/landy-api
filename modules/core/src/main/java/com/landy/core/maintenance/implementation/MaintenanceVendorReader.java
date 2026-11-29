package com.landy.core.maintenance.implementation;

import java.util.Arrays;
import java.util.List;

import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorSearchRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorSearchRepository.MapClusterRow;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorSearchRepository.VendorDistance;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse.Bounds;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse.Marker;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendor;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.MaintenanceMapMarkerType;

/**
 * 임대인용 활성 업체 조회만 담당한다. 연락처는 조회 결과에 포함하지 않는다.
 * 리스트 뷰(거리순 페이지)와 지도 뷰(뷰포트 전건)는 계약이 달라 별도 메서드로 둔다.
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MaintenanceVendorReader {

    private static final double MIN_LATITUDE = -90;
    private static final double MAX_LATITUDE = 90;
    private static final double MIN_LONGITUDE = -180;
    private static final double MAX_LONGITUDE = 180;
    private static final int MAX_MAP_LIMIT = 500;
    private static final int CLUSTER_THRESHOLD = 10;
    private static final int GRID_CELL_PIXELS = 96;
    // EPSG:3857의 세계 너비다. 지상 실제 거리가 아니라 줌의 논리 픽셀을 투영 좌표로 환산한다.
    private static final double WEB_MERCATOR_WORLD_METERS = 2 * Math.PI * 6378137;
    private static final int MAX_MAP_ZOOM = 22;
    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory(new PrecisionModel(), 4326);

    private final MaintenanceVendorSearchRepository maintenanceVendorSearchRepository;
    private final ObjectMapper objectMapper;

    /** 1부터 시작하는 공개 페이지 번호를 DB 조회 시작 위치로 변환한다. 거리 없는 업체는 마지막에 유지한다. */
    public MaintenanceVendorListResponse findVendors(
            ExternalMaintenanceCategory category,
            Double latitude,
            Double longitude,
            int page,
            int size,
            String keyword) {
        String searchKeyword = keyword == null ? "" : keyword.trim();
        if (searchKeyword.length() > 100
                || page < 1
                || size < 1
                || size > 100
                || (latitude == null) != (longitude == null)
                || (latitude != null
                        && (!Double.isFinite(latitude)
                                || !Double.isFinite(longitude)
                                || latitude < -90
                                || latitude > 90
                                || longitude < -180
                                || longitude > 180))) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        if (((long) page - 1) * size > Integer.MAX_VALUE) {
            return MaintenanceVendorListResponse.of(List.of(), page, size, false);
        }
        String keywordPattern =
                "%" + searchKeyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        Slice<VendorDistance> vendorSlice = maintenanceVendorSearchRepository.findPage(
                category == null ? null : category.name(),
                latitude,
                longitude,
                keywordPattern,
                PageRequest.of(page - 1, size));
        List<MaintenanceVendorResponse> vendorResponses = vendorSlice.stream()
                .map(row -> toVendorResponse(row.getVendor(), row.getDistanceKm()))
                .toList();
        return MaintenanceVendorListResponse.of(vendorResponses, page, size, vendorSlice.hasNext());
    }

    /**
     * 지도 뷰포트(bbox) 안의 활성 업체를 마커 최소 필드로 반환한다. 페이지네이션을 두지 않는 이유는
     * 화면 영역 안의 마커가 하나라도 빠지면 지도가 어긋나기 때문이다. 대신 limit+1건을 읽어 상한을 넘으면
     * items는 limit까지만 내리고 truncated로 알린다.
     * 유효한 위치가 없는 업체는 공간 검색에서 제외하므로 같은 조건의 리스트 조회보다 건수가 적다.
     * 경도만 예외적으로 거절하지 않고 유효 범위로 clamp한다. 줌아웃 시 지도 SDK가 360도를 넘는 값을 주기 때문이다.
     */
    public MaintenanceMapVendorListResponse findMapVendors(
            ExternalMaintenanceCategory category,
            Double southwestLatitude,
            Double southwestLongitude,
            Double northeastLatitude,
            Double northeastLongitude,
            int limit) {
        if (!isValidBounds(southwestLatitude, southwestLongitude, northeastLatitude, northeastLongitude)
                || limit < 1
                || limit > MAX_MAP_LIMIT) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        double boundedWestLongitude = clampLongitude(southwestLongitude);
        double boundedEastLongitude = clampLongitude(northeastLongitude);
        // Envelope는 역전된 경도를 정렬하므로 기존 빈 결과 계약을 먼저 처리한다.
        if (boundedWestLongitude > boundedEastLongitude) {
            return MaintenanceMapVendorListResponse.of(List.of(), false);
        }
        Slice<MaintenanceVendor> vendorSlice = findVendorsInViewport(
                category, southwestLatitude, boundedWestLongitude, northeastLatitude, boundedEastLongitude, limit);
        List<MaintenanceMapVendor> mapVendors =
                vendorSlice.stream().map(MaintenanceVendorReader::toMapVendor).toList();
        return MaintenanceMapVendorListResponse.of(mapVendors, vendorSlice.hasNext());
    }

    /** 보정 후 경도가 같으면 해당 경도선도 기존처럼 조회한다. 역전된 경도는 호출자가 먼저 처리한다. */
    private Slice<MaintenanceVendor> findVendorsInViewport(
            ExternalMaintenanceCategory category, double south, double west, double north, double east, int limit) {
        Geometry viewport = GEOMETRY_FACTORY.toGeometry(new Envelope(west, east, south, north));
        return maintenanceVendorSearchRepository.findInBounds(
                category == null ? null : category.name(), viewport, PageRequest.of(0, limit));
    }

    private static MaintenanceMapVendor toMapVendor(MaintenanceVendor vendor) {
        return MaintenanceMapVendor.of(
                vendor.getVendorId(),
                vendor.getName(),
                vendor.getLatitude(),
                vendor.getLongitude(),
                vendor.getCategories().stream()
                        .map(MaintenanceContractMapper::toContract)
                        .toList(),
                vendor.getSourceLocationLabel());
    }

    /**
     * 활성 업체만 찾아 임대인에게 공개할 상세 정보를 반환하고 미등록·비활성 업체는 조회를 거절한다.
     */
    public MaintenanceVendorResponse getVendor(Long vendorId) {
        MaintenanceVendor vendor = maintenanceVendorSearchRepository
                .findActive(vendorId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.MAINTENANCE_VENDOR_NOT_FOUND));
        return toVendorResponse(vendor, null);
    }

    private static MaintenanceVendorResponse toVendorResponse(MaintenanceVendor vendor, Double distanceKm) {
        return MaintenanceVendorResponse.of(
                vendor.getVendorId(),
                vendor.getName(),
                vendor.getAddress(),
                vendor.getLatitude(),
                vendor.getLongitude(),
                vendor.getCategories().stream()
                        .map(MaintenanceContractMapper::toContract)
                        .toList(),
                vendor.getServiceAreaDescription(),
                distanceKm);
    }

    /** 화면 안 업체 10개부터 클러스터링을 켜며, 한 칸의 업체가 1개이면 개별 핀을 유지한다. */
    public MaintenanceMapClusterResponse findMapClusters(
            ExternalMaintenanceCategory category,
            Double southwestLatitude,
            Double southwestLongitude,
            Double northeastLatitude,
            Double northeastLongitude,
            Integer zoom,
            int limit) {
        if (!isValidBounds(southwestLatitude, southwestLongitude, northeastLatitude, northeastLongitude)
                || zoom == null
                || zoom < 0
                || zoom > MAX_MAP_ZOOM
                || limit < 1
                || limit > MAX_MAP_LIMIT) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        double west = clampLongitude(southwestLongitude);
        double east = clampLongitude(northeastLongitude);
        if (west >= east) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        Slice<MapClusterRow> clusterSlice = maintenanceVendorSearchRepository.findClustersInBounds(
                category == null ? null : category.name(),
                southwestLatitude,
                west,
                northeastLatitude,
                east,
                WEB_MERCATOR_WORLD_METERS * GRID_CELL_PIXELS / Math.scalb(256.0, zoom),
                PageRequest.of(0, limit));
        if (clusterSlice.isEmpty()) {
            return new MaintenanceMapClusterResponse(List.of(), 0, false);
        }
        long totalCount = clusterSlice.getContent().getFirst().getTotalCount();
        if (totalCount < CLUSTER_THRESHOLD) {
            // 기준 미만이면 같은 칸의 업체도 나눠 보여 준다. 다시 읽는 업체는 기준 미만이라 힙 부담이 없다.
            Slice<MaintenanceVendor> vendorSlice =
                    findVendorsInViewport(category, southwestLatitude, west, northeastLatitude, east, limit);
            List<Marker> vendorMarkers = vendorSlice.stream()
                    .map(vendor -> vendorMarker(toMapVendor(vendor)))
                    .toList();
            return new MaintenanceMapClusterResponse(vendorMarkers, totalCount, vendorSlice.hasNext());
        }
        List<Marker> markers = clusterSlice.stream()
                .map(row -> toMapMarker(row, zoom, category))
                .toList();
        return new MaintenanceMapClusterResponse(markers, totalCount, clusterSlice.hasNext());
    }

    private static Marker vendorMarker(MaintenanceMapVendor vendor) {
        return new Marker(
                MaintenanceMapMarkerType.VENDOR, vendor.latitude(), vendor.longitude(), 1, vendor, null, null);
    }

    private Marker toMapMarker(MapClusterRow row, int zoom, ExternalMaintenanceCategory category) {
        if (row.getCount() == 1) {
            return vendorMarker(MaintenanceMapVendor.of(
                    row.getVendorId(),
                    row.getName(),
                    row.getLatitude(),
                    row.getLongitude(),
                    Arrays.stream(objectMapper.readValue(row.getCategoriesJson(), MaintenanceCategory[].class))
                            .map(MaintenanceContractMapper::toContract)
                            .toList(),
                    row.getSourceLocationLabel()));
        }
        // 렌더링용 식별자다. 화면에 걸친 격자는 같은 ID여도 포함 업체와 개수가 달라질 수 있다.
        String clusterId = "grid-v2:" + zoom + ":" + row.getCellX() + ":" + row.getCellY() + ":"
                + (category == null ? "ALL" : category.name());
        return new Marker(
                MaintenanceMapMarkerType.CLUSTER,
                row.getLatitude(),
                row.getLongitude(),
                row.getCount(),
                null,
                clusterId,
                new Bounds(row.getSwLat(), row.getSwLng(), row.getNeLat(), row.getNeLng()));
    }

    /** 위도는 유효 범위와 남쪽이 북쪽보다 작은지 확인한다. 경도는 유한 여부만 검사하고 범위 보정은 조회 전에 수행한다. */
    private static boolean isValidBounds(
            Double southwestLatitude, Double southwestLongitude, Double northeastLatitude, Double northeastLongitude) {
        if (southwestLatitude == null
                || southwestLongitude == null
                || northeastLatitude == null
                || northeastLongitude == null) {
            return false;
        }
        if (!Double.isFinite(southwestLatitude)
                || !Double.isFinite(southwestLongitude)
                || !Double.isFinite(northeastLatitude)
                || !Double.isFinite(northeastLongitude)) {
            return false;
        }
        return southwestLatitude >= MIN_LATITUDE
                && northeastLatitude <= MAX_LATITUDE
                && southwestLatitude < northeastLatitude;
    }

    /**
     * 지도 SDK가 넘긴 범위 밖 경도를 -180~180으로 보정해 저장소 검색에 사용한다.
     */
    private static double clampLongitude(double longitude) {
        return Math.min(MAX_LONGITUDE, Math.max(MIN_LONGITUDE, longitude));
    }
}
