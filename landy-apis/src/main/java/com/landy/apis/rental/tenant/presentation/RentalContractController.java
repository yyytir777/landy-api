package com.landy.apis.rental.tenant.presentation;

import java.time.LocalDate;
import java.time.YearMonth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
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

import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.tenant.presentation.dto.CreateRentalContractRequest;
import com.landy.apis.rental.tenant.presentation.dto.RentalContractListResponse;
import com.landy.apis.rental.tenant.presentation.dto.RentalContractResponse;
import com.landy.apis.rental.tenant.presentation.dto.RentalContractSummaryResponse;
import com.landy.apis.rental.tenant.presentation.dto.TenantNotificationRequest;
import com.landy.apis.rental.tenant.presentation.dto.UpdateTenantRequest;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantRoomAvailabilityResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;
import com.landy.web.auth.presentation.Auth;
import com.landy.web.global.presentation.paging.Pagination;
import com.landy.web.global.presentation.paging.PaginationRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/rental-contracts")
public class RentalContractController {

    private final TenantUseCase tenantUseCase;
    private final TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @GetMapping
    public ResponseEntity<RentalContractListResponse> getTenants(
            @Auth Long userId, @RequestParam(required = false) Long propertyId) {
        TenantListResponse response = tenantUseCase.getTenants(userId, propertyId);
        return ResponseEntity.status(HttpStatus.OK).body(RentalContractListResponse.from(response));
    }

    @GetMapping("/room-availability")
    public ResponseEntity<TenantRoomAvailabilityResponse> getRoomAvailability(
            @Auth Long userId,
            @RequestParam(required = false) Long propertyId,
            @RequestParam @NotBlank @Size(max = 255) String roomNumber,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(required = false) Long excludeTenantId) {
        TenantRoomAvailabilityResponse response =
                tenantUseCase.getRoomAvailability(userId, propertyId, roomNumber, startDate, endDate, excludeTenantId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @GetMapping("/{tenantId}")
    public ResponseEntity<RentalContractResponse> getTenant(@Auth Long userId, @PathVariable Long tenantId) {
        TenantResponse response = tenantUseCase.getTenant(userId, tenantId);
        return ResponseEntity.status(HttpStatus.OK).body(RentalContractResponse.from(response));
    }

    @GetMapping("/{tenantId}/summary")
    public ResponseEntity<RentalContractSummaryResponse> getTenantSummary(
            @Auth Long userId,
            @PathVariable Long tenantId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth billingMonth) {
        TenantSummaryResponse response = tenantBillingQueryUseCase.getTenantSummary(userId, tenantId, billingMonth);
        return ResponseEntity.status(HttpStatus.OK).body(RentalContractSummaryResponse.from(response));
    }

    @GetMapping("/{tenantId}/collection")
    public ResponseEntity<TenantCollectionResponse> getTenantCollection(
            @Auth Long userId, @PathVariable Long tenantId) {
        TenantCollectionResponse response = tenantBillingQueryUseCase.getTenantCollection(userId, tenantId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @GetMapping("/{tenantId}/billings")
    public ResponseEntity<TenantBillingListResponse> getTenantBillings(
            @Auth Long userId,
            @PathVariable Long tenantId,
            @Parameter(hidden = true) @Pagination PaginationRequest pagination,
            @Parameter(description = "다음 귀속월까지 유효한 청구를 포함합니다. 기본 false이며 실제 미래 선납은 옵션과 무관하게 보존합니다.")
                    @RequestParam(defaultValue = "false")
                    boolean includeNextMonth) {
        TenantBillingListResponse tenantBillingListResponse =
                tenantBillingQueryUseCase.getBillings(userId, tenantId, pagination.toQuery(), includeNextMonth);
        return ResponseEntity.ok(tenantBillingListResponse);
    }

    @PostMapping
    public ResponseEntity<CreateTenantResponse> createTenant(
            @Auth Long userId, @Valid @RequestBody CreateRentalContractRequest request) {
        Long tenantId = tenantUseCase.createTenant(userId, request.toCommand());
        CreateTenantResponse response = CreateTenantResponse.of(tenantId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PatchMapping("/{tenantId}")
    public ResponseEntity<RentalContractResponse> updateTenant(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody UpdateTenantRequest request) {
        UpdateTenantResponse response = tenantUseCase.updateTenant(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(RentalContractResponse.from(response));
    }

    @DeleteMapping("/{tenantId}")
    public ResponseEntity<Void> deleteTenant(@Auth Long userId, @PathVariable Long tenantId) {
        tenantUseCase.deleteTenant(userId, tenantId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    @PatchMapping("/{tenantId}/notification")
    public ResponseEntity<TenantNotificationResponse> updateTenantNotification(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody TenantNotificationRequest request) {
        TenantNotificationResponse response =
                tenantUseCase.updateTenantNotification(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }
}
