package com.landy.admin.contractocr.presentation;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.contractocr.presentation.dto.ContractOcrAnalysisCompletionRequest;
import com.landy.admin.contractocr.presentation.dto.ContractOcrFailureRequest;
import com.landy.contractocr.application.ContractOcrCallbackRouter;

/**
 * Lambda worker가 분석 성공 또는 실패를 알리는 내부 callback API다.
 */
@RestController("adminContractOcrCallbackController")
@RequiredArgsConstructor
@RequestMapping("/internal/v1/contract-ocr/attempts/{attemptId}")
public class ContractOcrCallbackController {

    private final ContractOcrCallbackRouter callbackService;

    @PostMapping("/analysis-completion")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseEntity<Void> completeAnalysis(
            @PathVariable UUID attemptId, @Valid @RequestBody ContractOcrAnalysisCompletionRequest request) {
        callbackService.completeAnalysis(attemptId.toString(), request.toCommand());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/failure")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseEntity<Void> fail(
            @PathVariable UUID attemptId, @Valid @RequestBody ContractOcrFailureRequest request) {
        callbackService.fail(attemptId.toString(), request.toCommand());
        return ResponseEntity.accepted().build();
    }
}
