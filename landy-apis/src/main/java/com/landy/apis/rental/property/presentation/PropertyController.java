package com.landy.apis.rental.property.presentation;

import java.time.YearMonth;

import jakarta.validation.Valid;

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
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.property.presentation.dto.CreatePropertyRequest;
import com.landy.apis.rental.property.presentation.dto.LegacyPropertySummaryResponse;
import com.landy.apis.rental.property.presentation.dto.PropertyBillingSummaryResponse;
import com.landy.apis.rental.property.presentation.dto.UpdatePropertyRequest;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.property.application.dto.CreatePropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertyListResponse;
import com.landy.usecases.rental.property.application.dto.PropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/properties")
public class PropertyController {

    private final PropertyUseCase propertyUseCase;

    @GetMapping
    public ResponseEntity<PropertyListResponse> getProperties(@Auth Long userId) {
        PropertyListResponse response = propertyUseCase.getProperties(userId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @GetMapping("/{propertyId}")
    public ResponseEntity<PropertyResponse> getProperty(@Auth Long userId, @PathVariable Long propertyId) {
        PropertyResponse response = propertyUseCase.getProperty(userId, propertyId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /** @deprecated 대체 경로 /v1/properties/{propertyId}/billing-summary를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/properties/{propertyId}/billing-summary")
    @GetMapping("/{propertyId}/summary")
    public ResponseEntity<LegacyPropertySummaryResponse> getPropertySummary(
            @Auth Long userId,
            @PathVariable Long propertyId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth billingMonth) {
        PropertySummaryResponse response = propertyUseCase.getPropertySummary(userId, propertyId, billingMonth);
        return ResponseEntity.status(HttpStatus.OK).body(LegacyPropertySummaryResponse.from(response));
    }

    @GetMapping("/{propertyId}/billing-summary")
    public ResponseEntity<PropertyBillingSummaryResponse> getPropertyBillingSummary(
            @Auth Long userId,
            @PathVariable Long propertyId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth billingMonth) {
        PropertySummaryResponse response = propertyUseCase.getPropertySummary(userId, propertyId, billingMonth);
        return ResponseEntity.status(HttpStatus.OK).body(PropertyBillingSummaryResponse.from(response));
    }

    @PostMapping
    public ResponseEntity<CreatePropertyResponse> createProperty(
            @Auth Long userId, @Valid @RequestBody CreatePropertyRequest request) {
        CreatePropertyResponse createPropertyResponse = propertyUseCase.createProperty(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED).body(createPropertyResponse);
    }

    @PatchMapping("/{propertyId}")
    public ResponseEntity<UpdatePropertyResponse> updateProperty(
            @Auth Long userId, @PathVariable Long propertyId, @Valid @RequestBody UpdatePropertyRequest request) {
        UpdatePropertyResponse response = propertyUseCase.updateProperty(userId, propertyId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @DeleteMapping("/{propertyId}")
    public ResponseEntity<Void> deleteProperty(@Auth Long userId, @PathVariable Long propertyId) {
        propertyUseCase.deleteProperty(userId, propertyId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}
