package com.landy.apis.maintenance.presentation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.maintenance.presentation.dto.MaintenanceDraftRequest;
import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/maintenance-requests")
public class MaintenanceRequestController {

    private final MaintenanceRequestUseCase maintenanceRequestUseCase;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MaintenanceRequestDetail create(@Auth Long userId, @Valid @RequestBody MaintenanceDraftRequest input) {
        Long createdRequestId = maintenanceRequestUseCase.create(userId, input.toCommand());
        return maintenanceRequestUseCase.detail(userId, createdRequestId);
    }

    @GetMapping
    public MaintenanceRequestListResponse list(
            @Auth Long userId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return maintenanceRequestUseCase.list(userId, page, size);
    }

    @GetMapping("/{requestId}")
    public MaintenanceRequestDetail detail(@Auth Long userId, @PathVariable @Positive Long requestId) {
        return maintenanceRequestUseCase.detail(userId, requestId);
    }

    @PatchMapping("/{requestId}")
    public MaintenanceRequestDetail replace(
            @Auth Long userId,
            @PathVariable @Positive Long requestId,
            @Valid @RequestBody MaintenanceDraftRequest input) {
        maintenanceRequestUseCase.replace(userId, requestId, input.toCommand());
        return maintenanceRequestUseCase.detail(userId, requestId);
    }

    @DeleteMapping("/{requestId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@Auth Long userId, @PathVariable @Positive Long requestId) {
        maintenanceRequestUseCase.delete(userId, requestId);
    }

    @PostMapping("/{requestId}/submit")
    public MaintenanceRequestDetail submit(@Auth Long userId, @PathVariable @Positive Long requestId) {
        maintenanceRequestUseCase.submit(userId, requestId);
        return maintenanceRequestUseCase.detail(userId, requestId);
    }

    @PostMapping("/{requestId}/close")
    public MaintenanceRequestDetail close(@Auth Long userId, @PathVariable @Positive Long requestId) {
        maintenanceRequestUseCase.close(userId, requestId);
        return maintenanceRequestUseCase.detail(userId, requestId);
    }

    @GetMapping("/{requestId}/quotes")
    public MaintenanceComparisonResponse comparison(@Auth Long userId, @PathVariable @Positive Long requestId) {
        return maintenanceRequestUseCase.comparison(userId, requestId);
    }
}
