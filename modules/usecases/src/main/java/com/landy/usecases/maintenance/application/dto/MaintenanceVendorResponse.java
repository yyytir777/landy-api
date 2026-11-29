package com.landy.usecases.maintenance.application.dto;

import java.util.List;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;

public record MaintenanceVendorResponse(
        Long vendorId,
        String name,
        String address,
        Double latitude,
        Double longitude,
        List<ExternalMaintenanceCategory> categories,
        String serviceAreaDescription,
        Double distanceKm) {

    public static MaintenanceVendorResponse of(
            Long vendorId,
            String name,
            String address,
            Double latitude,
            Double longitude,
            List<ExternalMaintenanceCategory> categories,
            String serviceAreaDescription,
            Double distanceKm) {
        return new MaintenanceVendorResponse(
                vendorId, name, address, latitude, longitude, categories, serviceAreaDescription, distanceKm);
    }
}
