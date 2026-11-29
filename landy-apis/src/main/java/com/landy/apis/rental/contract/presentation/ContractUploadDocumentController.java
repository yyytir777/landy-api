package com.landy.apis.rental.contract.presentation;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.contract.presentation.dto.ContractDraftHttpResponse;
import com.landy.apis.rental.contract.presentation.dto.ContractUploadDocumentResponse;
import com.landy.apis.rental.contract.presentation.dto.RegisterContractTenantRequest;
import com.landy.apis.rental.contract.presentation.dto.SaveContractDraftRequest;
import com.landy.usecases.rental.contract.application.ContractDocumentUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationResponse;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.web.auth.presentation.Auth;

/** 본인 업로드 문서의 검수 재요청·초안 수정·등록·제외를 제공한다. */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/contract-uploads/{uploadId}/documents/{documentId}")
public class ContractUploadDocumentController {

    private final ContractDocumentUseCase contractDocumentUseCase;
    private final ContractUploadResponseAssembler contractUploadResponseAssembler;

    @PostMapping("/retry")
    public ResponseEntity<ContractUploadDocumentResponse> retry(
            @Auth Long userId,
            @PathVariable UUID uploadId,
            @PathVariable UUID documentId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String idempotencyKey) {
        ContractDocumentSnapshot retriedDocument =
                contractDocumentUseCase.retry(userId, uploadId.toString(), documentId.toString(), idempotencyKey);
        ContractUploadDocumentResponse documentResponse = contractUploadResponseAssembler.document(retriedDocument);
        return ResponseEntity.accepted().body(documentResponse);
    }

    @GetMapping("/draft")
    public ResponseEntity<ContractDraftHttpResponse> getDraft(
            @Auth Long userId, @PathVariable UUID uploadId, @PathVariable UUID documentId) {
        ContractDraftResponse draftResponse =
                contractDocumentUseCase.getDraft(userId, uploadId.toString(), documentId.toString());
        return ResponseEntity.ok(ContractDraftHttpResponse.from(draftResponse));
    }

    @PutMapping("/draft")
    public ResponseEntity<ContractDraftHttpResponse> saveDraft(
            @Auth Long userId,
            @PathVariable UUID uploadId,
            @PathVariable UUID documentId,
            @Valid @RequestBody SaveContractDraftRequest request) {
        ContractDraftResponse draftResponse = contractDocumentUseCase.saveDraft(
                userId, uploadId.toString(), documentId.toString(), request.toCommand());
        return ResponseEntity.ok(ContractDraftHttpResponse.from(draftResponse));
    }

    @PostMapping("/discard")
    public ResponseEntity<ContractUploadDocumentResponse> discard(
            @Auth Long userId, @PathVariable UUID uploadId, @PathVariable UUID documentId) {
        ContractDocumentSnapshot discardedDocument =
                contractDocumentUseCase.discard(userId, uploadId.toString(), documentId.toString());
        ContractUploadDocumentResponse documentResponse = contractUploadResponseAssembler.document(discardedDocument);
        return ResponseEntity.ok(documentResponse);
    }

    @PostMapping("/registration")
    public ResponseEntity<ContractTenantRegistrationResponse> register(
            @Auth Long userId,
            @PathVariable UUID uploadId,
            @PathVariable UUID documentId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody RegisterContractTenantRequest request) {
        ContractTenantRegistrationResponse registrationResponse = contractDocumentUseCase.register(
                userId, uploadId.toString(), documentId.toString(), idempotencyKey, request.toCommand());
        return ResponseEntity.status(201).body(registrationResponse);
    }
}
