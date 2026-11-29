package com.landy.core.maintenance.domain.vo;

import java.util.List;

import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;

public record MaintenanceDraftData(
        Long propertyId,
        String addressSnapshot,
        Double latitude,
        Double longitude,
        String locationDetail,
        MaintenanceCategory category,
        String description,
        MaintenanceTiming preferredTiming,
        List<Long> draftVendorIds) {

    public MaintenanceDraftData {
        MaintenanceValidation.require(propertyId == null || propertyId > 0);
        MaintenanceValidation.coordinates(latitude, longitude);
        MaintenanceValidation.length(addressSnapshot, 500);
        MaintenanceValidation.length(locationDetail, 500);
        MaintenanceValidation.length(description, 5000);
        draftVendorIds = draftVendorIds == null ? List.of() : draftVendorIds;
        MaintenanceValidation.require(draftVendorIds.stream().noneMatch(java.util.Objects::isNull));
        draftVendorIds = List.copyOf(draftVendorIds);
        MaintenanceValidation.require(draftVendorIds.size() <= 5
                && draftVendorIds.stream().allMatch(id -> id > 0)
                && draftVendorIds.stream().distinct().count() == draftVendorIds.size());
    }

    public void validateForSubmission() {
        MaintenanceValidation.required(addressSnapshot);
        MaintenanceValidation.required(description);
        MaintenanceValidation.require(category != null
                && preferredTiming != null
                && description.strip().length() >= 10
                && !draftVendorIds.isEmpty());
    }
}
