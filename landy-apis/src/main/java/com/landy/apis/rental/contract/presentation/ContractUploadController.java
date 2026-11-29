package com.landy.apis.rental.contract.presentation;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.contract.presentation.dto.ContractUploadListResponse;
import com.landy.apis.rental.contract.presentation.dto.ContractUploadResponse;
import com.landy.apis.rental.contract.presentation.dto.CreateContractUploadRequest;
import com.landy.apis.rental.contract.presentation.dto.SubmitContractUploadRequest;
import com.landy.usecases.rental.contract.application.ContractJobListScope;
import com.landy.usecases.rental.contract.application.ContractJobPage;
import com.landy.usecases.rental.contract.application.ContractJobUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadCompletionResponse;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.web.auth.presentation.Auth;

/** 계약서 PUT 업로드·제출·검수 상태를 제공한다. */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/contract-uploads")
public class ContractUploadController {

    private final ContractJobUseCase contractJobUseCase;
    private final ContractUploadResponseAssembler contractUploadResponseAssembler;

    @PostMapping
    public ResponseEntity<ContractUploadResponse> create(
            @Auth Long userId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody CreateContractUploadRequest request) {
        ContractJobCreationResult createdJob =
                contractJobUseCase.createPutJob(userId, idempotencyKey, request.toCommand());
        ContractUploadResponse contractUploadResponse = contractUploadResponseAssembler.created(createdJob);
        return ResponseEntity.status(201).body(contractUploadResponse);
    }

    @PostMapping("/{uploadId}/files/{fileId}/upload-descriptor")
    public ResponseEntity<ContractUploadDescriptor> descriptor(
            @Auth Long userId, @PathVariable UUID uploadId, @PathVariable UUID fileId) {
        ContractUploadDescriptor contractUploadDescriptor =
                contractJobUseCase.refreshPutUploadDescriptor(userId, uploadId.toString(), fileId.toString());
        return ResponseEntity.ok(contractUploadDescriptor);
    }

    /** PUT 성공 응답을 잃거나 재시도에서 412를 받은 경우에도 검증된 원본 버전을 조회한다. 제출은 별도 요청이다. */
    @PostMapping("/{uploadId}/files/{fileId}/complete")
    public ResponseEntity<ContractUploadCompletionResponse> complete(
            @Auth Long userId, @PathVariable UUID uploadId, @PathVariable UUID fileId) {
        ContractUploadCompletionResponse completion =
                contractJobUseCase.completeUpload(userId, uploadId.toString(), fileId.toString());
        return ResponseEntity.ok(completion);
    }

    @PostMapping("/{uploadId}/submit")
    public ResponseEntity<ContractUploadResponse> submit(
            @Auth Long userId,
            @PathVariable UUID uploadId,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(min = 1, max = 128) String idempotencyKey,
            @Valid @RequestBody SubmitContractUploadRequest request) {
        String key = idempotencyKey == null ? "upload-submit-" + uploadId : idempotencyKey;
        ContractJobSnapshot submittedJob =
                contractJobUseCase.submit(userId, uploadId.toString(), key, request.toCommand());
        ContractUploadResponse contractUploadResponse = contractUploadResponseAssembler.detail(submittedJob);
        return ResponseEntity.ok(contractUploadResponse);
    }

    @GetMapping("/{uploadId}")
    public ResponseEntity<ContractUploadResponse> get(@Auth Long userId, @PathVariable UUID uploadId) {
        ContractJobSnapshot ownedJob = contractJobUseCase.getJob(userId, uploadId.toString());
        ContractUploadResponse contractUploadResponse = contractUploadResponseAssembler.detail(ownedJob);
        return ResponseEntity.ok(contractUploadResponse);
    }

    @GetMapping
    public ResponseEntity<ContractUploadListResponse> list(
            @Auth Long userId,
            @RequestParam(defaultValue = "ACTIVE") ContractJobListScope scope,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(20) int size) {
        ContractJobPage jobs = contractJobUseCase.getJobs(userId, scope, page, size);
        ContractUploadListResponse contractUploadListResponse = contractUploadResponseAssembler.list(jobs, page, size);
        return ResponseEntity.ok(contractUploadListResponse);
    }
}
