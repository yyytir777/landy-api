package com.landy.apis.maintenance.presentation;

import jakarta.validation.constraints.Positive;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import lombok.RequiredArgsConstructor;

import com.landy.usecases.maintenance.application.MaintenanceVendorQueryUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/maintenance-vendors")
public class MaintenanceVendorController {

    private final MaintenanceVendorQueryUseCase maintenanceVendorQueryUseCase;

    @GetMapping
    @SecurityRequirements
    public MaintenanceVendorListResponse list(
            @RequestParam(required = false) ExternalMaintenanceCategory category,
            @RequestParam(required = false) Double latitude,
            @RequestParam(required = false) Double longitude,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword) {
        return maintenanceVendorQueryUseCase.findVendors(category, latitude, longitude, page, size, keyword);
    }

    /** bbox 4개는 전부 필수다. 누락도 QUERY_PARAM_INVALID로 모으려고 서비스에서 검증한다. */
    @GetMapping("/map")
    @SecurityRequirements
    public MaintenanceMapVendorListResponse map(
            @RequestParam(required = false) Double swLat,
            @RequestParam(required = false) Double swLng,
            @RequestParam(required = false) Double neLat,
            @RequestParam(required = false) Double neLng,
            @RequestParam(required = false) ExternalMaintenanceCategory category,
            @RequestParam(defaultValue = "300") int limit) {
        return maintenanceVendorQueryUseCase.findMapVendors(category, swLat, swLng, neLat, neLng, limit);
    }

    @GetMapping("/{vendorId}")
    public MaintenanceVendorResponse detail(@PathVariable @Positive Long vendorId) {
        return maintenanceVendorQueryUseCase.getVendor(vendorId);
    }

    @GetMapping("/map/clusters")
    @SecurityRequirements
    public MaintenanceMapClusterResponse clusters(
            @RequestParam(required = false) Double swLat,
            @RequestParam(required = false) Double swLng,
            @RequestParam(required = false) Double neLat,
            @RequestParam(required = false) Double neLng,
            @RequestParam(required = false) ExternalMaintenanceCategory category,
            @RequestParam(required = false) Integer zoom,
            @RequestParam(defaultValue = "300") int limit) {
        return maintenanceVendorQueryUseCase.findMapClusters(category, swLat, swLng, neLat, neLng, zoom, limit);
    }
}
