package com.landy.admin.presentation;

import jakarta.validation.Valid;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminPropertyService;
import com.landy.admin.application.dto.AdminPropertyGeocodingResponse;
import com.landy.admin.application.dto.AdminPropertyListResponse;
import com.landy.admin.application.dto.AdminTenantListResponse;
import com.landy.admin.application.dto.AdminUpdatePropertyResponse;
import com.landy.admin.application.readmodel.AdminContractStatus;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.implementation.AdminPropertyGeocodingManager;
import com.landy.admin.presentation.dto.AdminTenantListHttpResponse;
import com.landy.admin.presentation.dto.AdminUpdatePropertyRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/properties")
public class AdminPropertyController {

    private final AdminPropertyService adminPropertyService;
    private final AdminPropertyGeocodingManager adminPropertyGeocodingManager;

    @PostMapping("/geocoding")
    public ResponseEntity<AdminPropertyGeocodingResponse> geocodeProperties() {
        AdminPropertyGeocodingResponse response = adminPropertyGeocodingManager.geocode();
        return ResponseEntity.ok(response);
    }

    @GetMapping
    public ResponseEntity<AdminPropertyListResponse> getProperties(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long propertyId,
            @RequestParam(required = false) String keyword,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminPropertyListResponse propertyListResponse =
                adminPropertyService.getProperties(userId, propertyId, keyword, pageable);
        return ResponseEntity.ok(propertyListResponse);
    }

    @PatchMapping("/{id}")
    public ResponseEntity<AdminUpdatePropertyResponse> updateProperty(
            @PathVariable Long id, @Valid @RequestBody AdminUpdatePropertyRequest request) {
        AdminUpdatePropertyResponse updatePropertyResponse =
                adminPropertyService.updateProperty(id, request.toCommand());
        return ResponseEntity.ok(updatePropertyResponse);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProperty(@PathVariable Long id) {
        adminPropertyService.deleteProperty(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/tenants")
    public ResponseEntity<AdminTenantListHttpResponse> getPropertyTenants(
            @PathVariable Long id,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) AdminContractType contractType,
            @RequestParam(required = false) AdminContractStatus contractStatus,
            @RequestParam(required = false) Boolean notifyEnabled,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminTenantListResponse tenantListResponse = adminPropertyService.getPropertyTenants(
                id,
                new AdminTenantSearchFilter(
                        null, tenantId, id, keyword, contractType, contractStatus, notifyEnabled, null, null),
                pageable);
        return ResponseEntity.ok(AdminTenantListHttpResponse.from(tenantListResponse));
    }
}
