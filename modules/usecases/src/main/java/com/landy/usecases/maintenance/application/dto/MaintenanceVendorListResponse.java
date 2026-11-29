package com.landy.usecases.maintenance.application.dto;

import java.util.List;

public record MaintenanceVendorListResponse(
        List<MaintenanceVendorResponse> items, int page, int size, boolean hasNext) {

    public static MaintenanceVendorListResponse of(
            List<MaintenanceVendorResponse> items, int page, int size, boolean hasNext) {
        return new MaintenanceVendorListResponse(items, page, size, hasNext);
    }
}
