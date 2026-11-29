package com.landy.core.maintenance.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.implementation.MaintenanceVendorReader;
import com.landy.usecases.maintenance.application.MaintenanceVendorQueryUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MaintenanceVendorQueryService implements MaintenanceVendorQueryUseCase {

    private final MaintenanceVendorReader maintenanceVendorReader;

    @Override
    public MaintenanceVendorListResponse findVendors(
            ExternalMaintenanceCategory category,
            Double latitude,
            Double longitude,
            int page,
            int size,
            String keyword) {
        return maintenanceVendorReader.findVendors(category, latitude, longitude, page, size, keyword);
    }

    @Override
    public MaintenanceMapVendorListResponse findMapVendors(
            ExternalMaintenanceCategory category,
            Double southwestLatitude,
            Double southwestLongitude,
            Double northeastLatitude,
            Double northeastLongitude,
            int limit) {
        return maintenanceVendorReader.findMapVendors(
                category, southwestLatitude, southwestLongitude, northeastLatitude, northeastLongitude, limit);
    }

    @Override
    public MaintenanceVendorResponse getVendor(Long vendorId) {
        return maintenanceVendorReader.getVendor(vendorId);
    }

    @Override
    public MaintenanceMapClusterResponse findMapClusters(
            ExternalMaintenanceCategory category,
            Double southwestLatitude,
            Double southwestLongitude,
            Double northeastLatitude,
            Double northeastLongitude,
            Integer zoom,
            int limit) {
        return maintenanceVendorReader.findMapClusters(
                category, southwestLatitude, southwestLongitude, northeastLatitude, northeastLongitude, zoom, limit);
    }
}
