package com.landy.apis.maintenance.presentation.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

public record MaintenanceDraftRequest(
        @Positive Long propertyId,
        ExternalMaintenanceCategory category,
        @Size(max = 5000) String description,
        @Size(max = 500) String addressSnapshot,
        @Size(max = 500) String locationDetail,
        Double latitude,
        Double longitude,
        ExternalMaintenanceTiming preferredTiming,
        @Size(max = 5) List<@NotNull @Positive Long> vendorIds) {

    public MaintenanceDraftCommand toCommand() {
        return new MaintenanceDraftCommand(
                propertyId,
                addressSnapshot,
                latitude,
                longitude,
                locationDetail,
                category,
                description,
                preferredTiming,
                vendorIds);
    }
}
