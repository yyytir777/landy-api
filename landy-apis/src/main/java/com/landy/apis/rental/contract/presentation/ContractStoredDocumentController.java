package com.landy.apis.rental.contract.presentation;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.contract.presentation.dto.ContractStoredDocumentHttpResponse;
import com.landy.usecases.rental.contract.application.ContractStoredDocumentUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentDetailResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentListResponse;
import com.landy.web.auth.presentation.Auth;

/** 본인 보관 계약서 목록·상세·삭제를 제공한다. */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/contract-documents")
public class ContractStoredDocumentController {

    private final ContractStoredDocumentUseCase contractStoredDocumentUseCase;

    @GetMapping
    public ResponseEntity<ContractStoredDocumentListResponse> list(
            @Auth Long userId,
            @RequestParam(required = false) @Min(1) Long propertyId,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        ContractStoredDocumentListResponse documents =
                contractStoredDocumentUseCase.getDocuments(userId, propertyId, page, size);
        return ResponseEntity.ok(documents);
    }

    @GetMapping("/{documentId}")
    public ResponseEntity<ContractStoredDocumentHttpResponse> get(@Auth Long userId, @PathVariable UUID documentId) {
        ContractStoredDocumentDetailResponse document = contractStoredDocumentUseCase.getDocument(userId, documentId);
        return ResponseEntity.ok(ContractStoredDocumentHttpResponse.from(document));
    }

    @DeleteMapping("/{documentId}")
    @ApiResponse(responseCode = "202", description = "보관 문서 삭제 작업 접수")
    public ResponseEntity<Void> delete(@Auth Long userId, @PathVariable UUID documentId) {
        contractStoredDocumentUseCase.delete(userId, documentId);
        return ResponseEntity.accepted().build();
    }
}
