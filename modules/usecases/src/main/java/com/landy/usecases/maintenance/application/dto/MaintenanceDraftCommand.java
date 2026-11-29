package com.landy.usecases.maintenance.application.dto;

import java.util.List;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

/** 초안의 공개 입력이다. 값 검증은 변환 시점에 수행하고 제출 자격은 도메인에 남긴다. */
public record MaintenanceDraftCommand(
        Long propertyId,
        String addressSnapshot,
        Double latitude,
        Double longitude,
        String locationDetail,
        ExternalMaintenanceCategory category,
        String description,
        ExternalMaintenanceTiming preferredTiming,
        List<Long> draftVendorIds) {

    public MaintenanceDraftCommand {
        MaintenanceCommandValidation.require(propertyId == null || propertyId > 0);
        MaintenanceCommandValidation.coordinates(latitude, longitude);
        MaintenanceCommandValidation.length(addressSnapshot, 500);
        MaintenanceCommandValidation.length(locationDetail, 500);
        MaintenanceCommandValidation.length(description, 5000);
        draftVendorIds = draftVendorIds == null ? List.of() : draftVendorIds;
        MaintenanceCommandValidation.require(draftVendorIds.stream().noneMatch(java.util.Objects::isNull));
        draftVendorIds = List.copyOf(draftVendorIds);
        MaintenanceCommandValidation.require(draftVendorIds.size() <= 5
                && draftVendorIds.stream().allMatch(id -> id > 0)
                && draftVendorIds.stream().distinct().count() == draftVendorIds.size());
    }
}
