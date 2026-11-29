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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.tenant.presentation.dto.CreateTenantRequest;
import com.landy.apis.rental.tenant.presentation.dto.LegacyTenantListResponse;
import com.landy.apis.rental.tenant.presentation.dto.LegacyTenantResponse;
import com.landy.apis.rental.tenant.presentation.dto.LegacyTenantSummaryResponse;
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

/** @deprecated {@link RentalContractController}의 임대계약 경로를 사용한다. */
@Deprecated(forRemoval = true)
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/tenants")
public class TenantController {

    private final TenantUseCase tenantUseCase;
    private final TenantBillingQueryUseCase tenantBillingQueryUseCase;

    /** @deprecated 대체 경로 /v1/rental-contracts를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts")
    @GetMapping
    public ResponseEntity<LegacyTenantListResponse> getTenants(
            @Auth Long userId, @RequestParam(required = false) Long propertyId) {
        TenantListResponse response = tenantUseCase.getTenants(userId, propertyId);
        return ResponseEntity.status(HttpStatus.OK).body(LegacyTenantListResponse.from(response));
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/room-availability를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/room-availability")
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

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}")
    @GetMapping("/{tenantId}")
    public ResponseEntity<LegacyTenantResponse> getTenant(@Auth Long userId, @PathVariable Long tenantId) {
        TenantResponse response = tenantUseCase.getTenant(userId, tenantId);
        return ResponseEntity.status(HttpStatus.OK).body(LegacyTenantResponse.from(response));
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/summary를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/summary")
    @GetMapping("/{tenantId}/summary")
    public ResponseEntity<LegacyTenantSummaryResponse> getTenantSummary(
            @Auth Long userId,
            @PathVariable Long tenantId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth billingMonth) {
        TenantSummaryResponse response = tenantBillingQueryUseCase.getTenantSummary(userId, tenantId, billingMonth);
        return ResponseEntity.status(HttpStatus.OK).body(LegacyTenantSummaryResponse.from(response));
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/collection를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/collection")
    @GetMapping("/{tenantId}/collection")
    public ResponseEntity<TenantCollectionResponse> getTenantCollection(
            @Auth Long userId, @PathVariable Long tenantId) {
        TenantCollectionResponse response = tenantBillingQueryUseCase.getTenantCollection(userId, tenantId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/billings를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/billings")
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

    /** @deprecated 대체 경로 /v1/rental-contracts를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts")
    @PostMapping
    public ResponseEntity<CreateTenantResponse> createTenant(
            @Auth Long userId, @Valid @RequestBody CreateTenantRequest request) {
        Long tenantId = tenantUseCase.createTenant(userId, request.toCommand());
        CreateTenantResponse response = CreateTenantResponse.of(tenantId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}")
    @PatchMapping("/{tenantId}")
    public ResponseEntity<LegacyTenantResponse> updateTenant(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody UpdateTenantRequest request) {
        UpdateTenantResponse response = tenantUseCase.updateTenant(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(LegacyTenantResponse.from(response));
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}")
    @DeleteMapping("/{tenantId}")
    public ResponseEntity<Void> deleteTenant(@Auth Long userId, @PathVariable Long tenantId) {
        tenantUseCase.deleteTenant(userId, tenantId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/notification를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/notification")
    @PatchMapping("/{tenantId}/notification")
    public ResponseEntity<TenantNotificationResponse> updateTenantNotification(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody TenantNotificationRequest request) {
        TenantNotificationResponse response =
                tenantUseCase.updateTenantNotification(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }
}
