package com.landy.core.maintenance.domain.entity;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.locationtech.jts.geom.Point;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceVendorStatus;

/**
 * 운영자가 DB에 일괄 적재하는 업체 원장 중 공개 업체 정보와 제출 검증에 쓰는 컬럼만 매핑한다.
 *
 * <p>수집 원본 정보(source 등)와 업체 연락처는 공개 경로가 쓰지 않으므로 매핑하지 않는다. 연락처는 관리자 상세가 별도
 * 읽기 매핑으로 조회한다.
 */
@Entity
@Table(name = "maintenance_vendors")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MaintenanceVendor extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "vendor_id")
    private Long vendorId;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    // DB가 원본 위경도로 계산한다. 공개 응답은 기존 숫자 컬럼을 사용한다.
    @Column(name = "location", insertable = false, updatable = false)
    private Point location;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "categories", nullable = false, columnDefinition = "jsonb")
    private List<MaintenanceCategory> categories;

    @Column(name = "service_area_description", length = 5000)
    private String serviceAreaDescription;

    // 지도 마커용 메타데이터. 운영자가 일괄 적재한다.
    // sourceLocationLabel은 업체 소재 동네이며 serviceAreaDescription(서비스 가능 지역)과 다르다.
    @Column(name = "source_location_label", length = 100)
    private String sourceLocationLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private MaintenanceVendorStatus status;

    public List<MaintenanceCategory> getCategories() {
        return List.copyOf(categories);
    }
}
