package com.landy.usecases.maintenance.application.dto;

import java.util.List;

/**
 * 뷰포트 조회 결과. 페이지네이션 대신 {@code truncated}로 상한 도달만 알린다.
 * 화면 영역 안의 마커는 전부 내려야 지도가 어긋나지 않기 때문이다.
 */
public record MaintenanceMapVendorListResponse(List<MaintenanceMapVendor> items, boolean truncated) {

    public static MaintenanceMapVendorListResponse of(List<MaintenanceMapVendor> items, boolean truncated) {
        return new MaintenanceMapVendorListResponse(items, truncated);
    }
}
