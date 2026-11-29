package com.landy.admin.contractocr.presentation;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.contractocr.presentation.dto.ContractOcrClaimRequest;
import com.landy.contractocr.application.ContractOcrCallbackRouter;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;

@RestController("adminContractOcrTaskController")
@RequiredArgsConstructor
@RequestMapping("/internal/v1/contract-ocr/tasks/{attemptId}")
public class ContractOcrTaskController {

    private final ContractOcrCallbackRouter claimService;

    @PostMapping("/claim")
    public ResponseEntity<ContractOcrClaimResponse> claim(
            @PathVariable UUID attemptId, @Valid @RequestBody ContractOcrClaimRequest request) {
        ContractOcrClaimResponse contractOcrClaimResponse =
                claimService.claim(attemptId.toString(), request.toCommand());
        return ResponseEntity.ok(contractOcrClaimResponse);
    }
}
