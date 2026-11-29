package com.landy.admin.presentation;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.dto.AdminContractDocumentDecisionResponse;
import com.landy.admin.application.dto.AdminContractDocumentDraftResponse;
import com.landy.admin.application.dto.AdminContractDocumentFilesResponse;
import com.landy.admin.application.dto.AdminContractDocumentListResponse;
import com.landy.admin.application.dto.AdminContractDocumentResponse;
import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.global.auth.AdminUserId;
import com.landy.admin.implementation.AdminOperationalDisplayReader;
import com.landy.admin.presentation.dto.AdminContractAnalysisHttpResponse;
import com.landy.admin.presentation.dto.AdminContractDocumentFilterStatus;
import com.landy.admin.presentation.dto.AdminContractDocumentListStatus;
import com.landy.admin.presentation.dto.AdminContractDraftHttpResponse;
import com.landy.admin.presentation.dto.AdminRegisterContractDocumentRequest;
import com.landy.admin.presentation.dto.AdminRejectContractDocumentRequest;
import com.landy.contractocr.application.ContractOcrAnalysisService;
import com.landy.contractocr.application.dto.ContractOcrAnalysisResponse;

/** 업로드 문서 검수와 선택 OCR의 관리자 진입점이다. OCR 요청 자체는 문서를 등록하지 않는다. */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/contract-documents")
public class AdminContractDocumentController {

    private final AdminContractDocumentService documents;
    private final ContractOcrAnalysisService analyses;
    private final AdminOperationalDisplayReader displayReader;

    @GetMapping
    public ResponseEntity<AdminContractDocumentListResponse> list(
            @RequestParam(defaultValue = "PENDING") AdminContractDocumentListStatus status,
            @RequestParam(required = false) UUID uploadId,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long propertyId,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) AdminContractDocumentFilterStatus documentStatus,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate updatedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate updatedTo,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @ParameterObject Pageable requestedPage) {
        AdminContractDocumentSearchCriteria search = new AdminContractDocumentSearchCriteria(
                userId,
                propertyId,
                tenantId,
                documentStatus == null ? null : documentStatus.name(),
                createdFrom,
                createdTo,
                updatedFrom,
                updatedTo);
        // 문서의 기존 0-based page 계약은 유지하고 Spring Data 바인더의 sort만 사용한다.
        AdminContractDocumentListResponse contractDocumentListResponse =
                requestedPage.getSort().isUnsorted()
                        ? documents.list(status.name(), uploadId, search, page, size)
                        : documents.list(status.name(), uploadId, search, page, size, requestedPage.getSort());
        return ResponseEntity.ok(displayReader.documents(contractDocumentListResponse));
    }

    @GetMapping("/{documentId}")
    public ResponseEntity<AdminContractDocumentResponse> detail(@PathVariable UUID documentId) {
        AdminContractDocumentResponse contractDocumentResponse = documents.detail(documentId);
        return ResponseEntity.ok(contractDocumentResponse);
    }

    @GetMapping("/{documentId}/files")
    public ResponseEntity<AdminContractDocumentFilesResponse> files(
            @AdminUserId Long adminId, @PathVariable UUID documentId) {
        AdminContractDocumentFilesResponse contractDocumentFilesResponse = documents.files(adminId, documentId);
        return ResponseEntity.ok(contractDocumentFilesResponse);
    }

    /** 보관 draft가 없는 최초 검수는 빈 입력으로 시작하고, 저장된 draft가 있으면 기존 값을 제공한다. */
    @GetMapping("/{documentId}/draft")
    public ResponseEntity<AdminContractDraftHttpResponse> draft(
            @AdminUserId Long adminId, @PathVariable UUID documentId) {
        Optional<AdminContractDocumentDraftResponse> draft = documents.findDraft(adminId, documentId);
        return draft.map(AdminContractDraftHttpResponse::from)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/{documentId}/registration")
    public ResponseEntity<AdminContractDocumentDecisionResponse> register(
            @AdminUserId Long adminId,
            @PathVariable UUID documentId,
            @Valid @RequestBody AdminRegisterContractDocumentRequest request) {
        AdminContractDocumentDecisionResponse contractDocumentDecisionResponse =
                documents.register(adminId, documentId, request.toCommand());
        return ResponseEntity.ok(contractDocumentDecisionResponse);
    }

    @PostMapping("/{documentId}/rejection")
    public ResponseEntity<AdminContractDocumentDecisionResponse> reject(
            @AdminUserId Long adminId,
            @PathVariable UUID documentId,
            @Valid @RequestBody AdminRejectContractDocumentRequest request) {
        AdminContractDocumentDecisionResponse contractDocumentDecisionResponse =
                documents.reject(adminId, documentId, request.toCommand());
        return ResponseEntity.ok(contractDocumentDecisionResponse);
    }

    @PostMapping("/{documentId}/ocr-analyses")
    public ResponseEntity<AdminContractAnalysisHttpResponse> requestAnalysis(
            @AdminUserId Long adminId, @PathVariable UUID documentId) {
        ContractOcrAnalysisResponse contractOcrAnalysisResponse = analyses.requestAnalysis(adminId, documentId);
        return ResponseEntity.accepted().body(AdminContractAnalysisHttpResponse.from(contractOcrAnalysisResponse));
    }

    @GetMapping("/{documentId}/ocr-analyses/latest")
    public ResponseEntity<AdminContractAnalysisHttpResponse> latestAnalysis(@PathVariable UUID documentId) {
        Optional<ContractOcrAnalysisResponse> latestAnalysis = analyses.findLatest(documentId);
        return latestAnalysis
                .map(AdminContractAnalysisHttpResponse::from)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
