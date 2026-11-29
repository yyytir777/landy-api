package com.landy.apis.maintenance.presentation;

import jakarta.validation.constraints.Positive;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/maintenance-quotes")
public class MaintenanceQuoteController {

    private final MaintenanceRequestUseCase maintenanceRequestUseCase;

    @GetMapping("/{quoteId}")
    public MaintenanceQuoteDetail detail(@Auth Long userId, @PathVariable @Positive Long quoteId) {
        return maintenanceRequestUseCase.quote(userId, quoteId);
    }
}
