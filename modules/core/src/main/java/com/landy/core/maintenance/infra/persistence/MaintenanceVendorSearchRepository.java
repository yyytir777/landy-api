package com.landy.core.maintenance.infra.persistence;

import java.util.Optional;

import org.locationtech.jts.geom.Geometry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.landy.core.maintenance.domain.entity.MaintenanceVendor;

/** 활성 업체 검색과 지도 조회를 선언형 JPA 쿼리로 처리한다. */
public interface MaintenanceVendorSearchRepository extends Repository<MaintenanceVendor, Long> {

    /** coalesce의 typed null은 좌표 생략 시에도 Hibernate가 Double로 바인딩하게 한다. */
    @Query("""
            select v as vendor,
                   function(ST_DistanceSphere as Double,
                       function('ST_Point', v.longitude, v.latitude, 4326),
                       function('ST_Point', coalesce(:longitude, cast(null as Double)),
                           coalesce(:latitude, cast(null as Double)), 4326),
                       6371008.8
                   ) / 1000.0 as distanceKm
            from MaintenanceVendor v
            where v.status = ACTIVE and v.deletedAt is null
              and v.name ilike :keywordPattern escape '!'
              and (cast(:category as String) is null
                   or function(jsonb_exists as Boolean, v.categories, cast(:category as String)) = true)
            order by distanceKm asc nulls last, v.vendorId asc
            """)
    Slice<VendorDistance> findPage(
            String category, Double latitude, Double longitude, String keywordPattern, Pageable pageable);

    /** 유효한 위치의 공간 인덱스를 사용하며 화면 경계선의 업체도 포함한다. */
    @Query("""
            select v from MaintenanceVendor v
            where v.status = ACTIVE and v.deletedAt is null
              and v.location is not null
              and intersects(v.location, :viewport) = true
              and (cast(:category as String) is null
                   or function(jsonb_exists as Boolean, v.categories, cast(:category as String)) = true)
            order by v.vendorId
            """)
    Slice<MaintenanceVendor> findInBounds(String category, Geometry viewport, Pageable pageable);

    @Query("""
            select v from MaintenanceVendor v
            where v.vendorId = :vendorId and v.status = ACTIVE and v.deletedAt is null
            """)
    Optional<MaintenanceVendor> findActive(Long vendorId);

    /**
     * 저장된 Web Mercator 좌표(V87)를 격자 칸 번호로 묶는다. 집계는 숫자 열만 다뤄 정렬·해시 크기를 줄이고,
     * 업체가 1개인 칸만 이름·분야·지역명을 PK로 읽는다. 전체 업체 수는 묶은 뒤 칸별 개수의 합이며
     * 마커 수 제한보다 먼저 계산되어 totalCount와 클러스터 크기를 보존한다.
     * 화면 전체 업체를 훑는 낮은 줌에는 공간 인덱스가 이득이 없어 위도·경도 조건만 사용한다.
     * 전체가 클러스터 기준 미만일 때의 개별 마커 전환은 호출자가 {@link #findInBounds}로 처리한다.
     */
    @Query(value = """
            WITH cells AS (
                SELECT CAST(sum(count(*)) OVER () AS bigint) AS total_count,
                       CAST(round(merc_x / :cellMeters) AS bigint) AS cell_x,
                       CAST(round(merc_y / :cellMeters) AS bigint) AS cell_y,
                       count(*) AS vendor_count, min(vendor_id) AS vendor_id,
                       avg(latitude) AS latitude, avg(longitude) AS longitude,
                       min(latitude) AS sw_lat, min(longitude) AS sw_lng,
                       max(latitude) AS ne_lat, max(longitude) AS ne_lng
                FROM maintenance_vendors
                WHERE status='ACTIVE' AND deleted_at IS NULL
                  AND latitude BETWEEN :swLat AND :neLat AND longitude BETWEEN :swLng AND :neLng
                  AND (CAST(:category AS text) IS NULL OR jsonb_exists(categories, CAST(:category AS text)))
                GROUP BY 2, 3
            )
            SELECT c.total_count AS "totalCount", c.cell_x AS "cellX", c.cell_y AS "cellY",
                   c.vendor_count AS "count", c.vendor_id AS "vendorId",
                   CASE WHEN c.vendor_count = 1 THEN
                       (SELECT v.name FROM maintenance_vendors v WHERE v.vendor_id = c.vendor_id) END AS "name",
                   CASE WHEN c.vendor_count = 1 THEN
                       (SELECT CAST(v.categories AS text) FROM maintenance_vendors v WHERE v.vendor_id = c.vendor_id)
                   END AS "categoriesJson",
                   CASE WHEN c.vendor_count = 1 THEN
                       (SELECT v.source_location_label FROM maintenance_vendors v WHERE v.vendor_id = c.vendor_id)
                   END AS "sourceLocationLabel",
                   c.latitude AS "latitude", c.longitude AS "longitude",
                   c.sw_lat AS "swLat", c.sw_lng AS "swLng", c.ne_lat AS "neLat", c.ne_lng AS "neLng"
            FROM cells c
            ORDER BY c.vendor_id
            """, nativeQuery = true)
    Slice<MapClusterRow> findClustersInBounds(
            String category,
            double swLat,
            double swLng,
            double neLat,
            double neLng,
            double cellMeters,
            Pageable pageable);

    interface VendorDistance {
        MaintenanceVendor getVendor();

        Double getDistanceKm();
    }

    interface MapClusterRow {
        long getTotalCount();

        long getCellX();

        long getCellY();

        long getCount();

        Long getVendorId();

        String getName();

        Double getLatitude();

        Double getLongitude();

        String getCategoriesJson();

        String getSourceLocationLabel();

        double getSwLat();

        double getSwLng();

        double getNeLat();

        double getNeLng();
    }
}
