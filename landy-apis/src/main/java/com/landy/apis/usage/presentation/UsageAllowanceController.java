package com.landy.apis.usage.presentation;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.usage.application.UsageAllowanceUseCase;
import com.landy.usecases.usage.application.dto.UsageAllowanceResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
public class UsageAllowanceController {

    private final UsageAllowanceUseCase usageAllowanceUseCase;

    @GetMapping("/v1/me/usage-allowances")
    public UsageAllowanceResponse getAllowances(@Auth Long userId) {
        return usageAllowanceUseCase.getAllowances(userId);
    }
}
