package com.landy.usecases.maintenance.application;

import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;

/** 유지보수 업체의 목록·지도 검색과 상세 조회를 제공하는 공개 계약이다. */
public interface MaintenanceVendorQueryUseCase {

    /**
     * 업체명 부분 검색과 분야·위치·페이지 입력을 전체 활성 업체 검색 작업에 전달한다.
     */
    MaintenanceVendorListResponse findVendors(
            ExternalMaintenanceCategory category,
            Double latitude,
            Double longitude,
            int page,
            int size,
            String keyword);

    /**
     * 지도 화면 영역 안의 활성 업체를 조회하고 표시 상한 초과 여부를 함께 반환한다.
     */
    MaintenanceMapVendorListResponse findMapVendors(
            ExternalMaintenanceCategory category,
            Double southwestLatitude,
            Double southwestLongitude,
            Double northeastLatitude,
            Double northeastLongitude,
            int limit);

    /** 화면 안 업체가 10개 이상이면 줌별 고정 격자의 2개 이상 업체를 묶어 반환한다. */
    MaintenanceMapClusterResponse findMapClusters(
            ExternalMaintenanceCategory category,
            Double southwestLatitude,
            Double southwestLongitude,
            Double northeastLatitude,
            Double northeastLongitude,
            Integer zoom,
            int limit);

    /** 임대인에게 공개할 활성 업체의 상세 정보만 조회한다. */
    MaintenanceVendorResponse getVendor(Long vendorId);
}
