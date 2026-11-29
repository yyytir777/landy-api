package com.landy.admin.presentation;

import jakarta.validation.Valid;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminReleasePolicyService;
import com.landy.admin.application.dto.AdminReleasePolicyListResponse;
import com.landy.admin.application.dto.AdminReleasePolicySummary;
import com.landy.admin.domain.type.AdminAppChannel;
import com.landy.admin.domain.type.AdminAppPlatform;
import com.landy.admin.presentation.dto.AdminUpdateReleasePolicyRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/release-policies")
public class AdminReleasePolicyController {

    private final AdminReleasePolicyService adminReleasePolicyService;

    @GetMapping
    public ResponseEntity<AdminReleasePolicyListResponse> getReleasePolicies(
            @RequestParam(required = false) AdminAppPlatform platform,
            @RequestParam(required = false) AdminAppChannel channel,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminReleasePolicyListResponse releasePolicyListResponse = platform == null && channel == null
                ? adminReleasePolicyService.getReleasePolicies(pageable)
                : adminReleasePolicyService.getReleasePolicies(platform, channel, pageable);
        return ResponseEntity.ok(releasePolicyListResponse);
    }

    @PatchMapping("/{appReleasePolicyId}")
    public ResponseEntity<AdminReleasePolicySummary> updateReleasePolicy(
            @PathVariable Long appReleasePolicyId, @RequestBody @Valid AdminUpdateReleasePolicyRequest request) {
        AdminReleasePolicySummary releasePolicySummary =
                adminReleasePolicyService.updateReleasePolicy(appReleasePolicyId, request.toCommand());
        return ResponseEntity.ok(releasePolicySummary);
    }
}
