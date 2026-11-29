package com.landy.admin.presentation;

import java.time.LocalDate;

import jakarta.validation.Valid;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminTenantService;
import com.landy.admin.application.dto.AdminTenantDetail;
import com.landy.admin.application.dto.AdminTenantListResponse;
import com.landy.admin.application.readmodel.AdminContractStatus;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.presentation.dto.AdminTenantDetailHttpResponse;
import com.landy.admin.presentation.dto.AdminTenantListHttpResponse;
import com.landy.admin.presentation.dto.AdminUpdateTenantRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/tenants")
public class AdminTenantController {

    private final AdminTenantService adminTenantService;

    @GetMapping
    public ResponseEntity<AdminTenantListHttpResponse> getTenants(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) Long propertyId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) AdminContractType contractType,
            @RequestParam(required = false) AdminContractStatus contractStatus,
            @RequestParam(required = false) Boolean notifyEnabled,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminTenantListResponse tenantListResponse = adminTenantService.getTenants(
                new AdminTenantSearchFilter(
                        userId,
                        tenantId,
                        propertyId,
                        keyword,
                        contractType,
                        contractStatus,
                        notifyEnabled,
                        startDate,
                        endDate),
                pageable);
        return ResponseEntity.ok(AdminTenantListHttpResponse.from(tenantListResponse));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminTenantDetailHttpResponse> getTenantDetail(@PathVariable Long id) {
        AdminTenantDetail tenantDetail = adminTenantService.getTenantDetail(id);
        return ResponseEntity.ok(AdminTenantDetailHttpResponse.from(tenantDetail));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<Void> updateTenant(
            @PathVariable Long id, @Valid @RequestBody AdminUpdateTenantRequest request) {
        adminTenantService.updateTenant(id, request.toCommand(), request.dueAlimtalkEnabled());
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteTenant(@PathVariable Long id) {
        adminTenantService.deleteTenant(id);
        return ResponseEntity.noContent().build();
    }
}
