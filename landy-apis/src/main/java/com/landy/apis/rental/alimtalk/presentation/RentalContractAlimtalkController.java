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

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/rental-contracts")
public class RentalContractAlimtalkController {

    private final TenantAlimtalkUseCase tenantAlimtalkUseCase;

    @PatchMapping("/{tenantId}/alimtalk")
    public ResponseEntity<TenantDueAlimtalkResponse> updateTenantDueAlimtalk(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody TenantDueAlimtalkRequest request) {
        TenantDueAlimtalkResponse response =
                tenantAlimtalkUseCase.updateDueAlimtalk(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @PatchMapping("/alimtalk")
    public ResponseEntity<TenantDueAlimtalkBulkResponse> updateAllTenantDueAlimtalk(
            @Auth Long userId, @Valid @RequestBody TenantDueAlimtalkRequest request) {
        TenantDueAlimtalkBulkResponse response =
                tenantAlimtalkUseCase.updateAllDueAlimtalk(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @GetMapping("/{tenantId}/alimtalk/preview")
    public ResponseEntity<AlimtalkPreviewResponse> previewAlimtalk(
            @Auth Long userId,
            @PathVariable Long tenantId,
            @RequestParam(defaultValue = "OVERDUE") ExternalAlimtalkType type) {
        AlimtalkPreviewResponse response = tenantAlimtalkUseCase.preview(userId, tenantId, type);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @PostMapping("/{tenantId}/alimtalk/overdue")
    public ResponseEntity<SendOverdueAlimtalkResponse> sendOverdueAlimtalk(
            @Auth Long userId, @PathVariable Long tenantId, @Valid @RequestBody SendOverdueAlimtalkRequest request) {
        SendOverdueAlimtalkResponse response = tenantAlimtalkUseCase.sendOverdue(userId, tenantId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }
}
