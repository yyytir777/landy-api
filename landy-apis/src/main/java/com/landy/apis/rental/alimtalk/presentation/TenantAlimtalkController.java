package com.landy.apis.rental.alimtalk.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

import com.landy.apis.rental.alimtalk.presentation.dto.SendOverdueAlimtalkRequest;
import com.landy.apis.rental.alimtalk.presentation.dto.TenantDueAlimtalkRequest;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;
import com.landy.web.auth.presentation.Auth;

/** @deprecated {@link RentalContractAlimtalkController}의 임대계약 경로를 사용한다. */
@Deprecated(forRemoval = true)
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/tenants")
public class TenantAlimtalkController {

    private final TenantAlimtalkUseCase tenantAlimtalkUseCase;

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/alimtalk를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/alimtalk")
    @PatchMapping("/{tenantId}/alimtalk")
    public ResponseEntity<TenantDueAlimtalkResponse> updateTenantDueAlimtalk(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody TenantDueAlimtalkRequest request) {
        TenantDueAlimtalkResponse response =
                tenantAlimtalkUseCase.updateDueAlimtalk(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/alimtalk를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/alimtalk")
    @PatchMapping("/alimtalk")
    public ResponseEntity<TenantDueAlimtalkBulkResponse> updateAllTenantDueAlimtalk(
            @Auth Long userId, @Valid @RequestBody TenantDueAlimtalkRequest request) {
        TenantDueAlimtalkBulkResponse response =
                tenantAlimtalkUseCase.updateAllDueAlimtalk(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/alimtalk/preview를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/alimtalk/preview")
    @GetMapping("/{tenantId}/alimtalk/preview")
    public ResponseEntity<AlimtalkPreviewResponse> previewAlimtalk(
            @Auth Long userId,
            @PathVariable Long tenantId,
            @RequestParam(defaultValue = "OVERDUE") ExternalAlimtalkType type) {
        AlimtalkPreviewResponse response = tenantAlimtalkUseCase.preview(userId, tenantId, type);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /** @deprecated 대체 경로 /v1/rental-contracts/{tenantId}/alimtalk/overdue를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rental-contracts/{tenantId}/alimtalk/overdue")
    @PostMapping("/{tenantId}/alimtalk/overdue")
    public ResponseEntity<SendOverdueAlimtalkResponse> sendOverdueAlimtalk(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody SendOverdueAlimtalkRequest request) {
        SendOverdueAlimtalkResponse response = tenantAlimtalkUseCase.sendOverdue(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }
}
