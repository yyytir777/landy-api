package com.landy.admin.presentation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminSignupResponse;
import com.landy.admin.implementation.AdminSignupReader;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/dashboard")
public class AdminDashboardController {

    private final AdminSignupReader adminSignupReader;

    @GetMapping("/signups")
    public ResponseEntity<AdminSignupResponse> getSignups(
            @RequestParam(required = false) String startDate, @RequestParam(required = false) String endDate) {
        AdminSignupResponse response = adminSignupReader.read(startDate, endDate);
        return ResponseEntity.ok(response);
    }
}
