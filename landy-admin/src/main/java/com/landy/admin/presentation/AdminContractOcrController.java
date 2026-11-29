package com.landy.admin.presentation;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.dto.AdminContractOcrDocumentListResponse;
import com.landy.admin.application.dto.AdminContractOcrDocumentSummary;
import com.landy.admin.application.dto.AdminContractOcrDraftResponse;
import com.landy.admin.application.dto.AdminContractOcrSourceViewResponse;
import com.landy.admin.global.auth.AdminUserId;
import com.landy.admin.presentation.dto.AdminContractDraftHttpResponse;
import com.landy.admin.presentation.dto.AdminContractOcrAnalysisCompletionRequest;

/**
 * @deprecated 관리자 검수는 /v1/admin/contract-documents를 사용한다. 기존 경로의 요청·응답은 전환 기간 유지한다.
 */
@Deprecated(forRemoval = false)
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/contract-ocr")
public class AdminContractOcrController {

    private final AdminContractDocumentService adminContractDocumentService;

    /** @deprecated GET /v1/admin/contract-documents를 사용하며 상태 입력은 PENDING/COMPLETED로 전달한다. */
    @Deprecated(forRemoval = false)
    @Operation(deprecated = true, description = "GET /v1/admin/contract-documents로 전환합니다. 상태 입력은 PENDING/COMPLETED입니다.")
    @GetMapping("/documents")
    public ResponseEntity<AdminContractOcrDocumentListResponse> getDocuments(
            @RequestParam(defaultValue = "pending") String status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) int size) {
        AdminContractOcrDocumentListResponse contractOcrDocumentListResponse =
                adminContractDocumentService.getDocuments(status, page, size);
        return ResponseEntity.ok(contractOcrDocumentListResponse);
    }

    /** @deprecated GET /v1/admin/contract-documents/{documentId}의 검수 상태·임차인 계약을 사용한다. */
    @Deprecated(forRemoval = false)
    @Operation(deprecated = true, description = "GET /v1/admin/contract-documents/{documentId}로 전환합니다.")
    @GetMapping("/documents/{documentId}")
    public ResponseEntity<AdminContractOcrDocumentSummary> getDocument(@PathVariable UUID documentId) {
        AdminContractOcrDocumentSummary contractOcrDocumentSummary =
                adminContractDocumentService.getDocument(documentId);
        return ResponseEntity.ok(contractOcrDocumentSummary);
    }

    /** @deprecated GET /v1/admin/contract-documents/{documentId}/files의 파일 열람 응답을 사용한다. */
    @Deprecated(forRemoval = false)
    @Operation(deprecated = true, description = "GET /v1/admin/contract-documents/{documentId}/files로 전환합니다.")
    @GetMapping("/documents/{documentId}/sources")
    public ResponseEntity<AdminContractOcrSourceViewResponse> getSourceViewUrls(
            @PathVariable UUID documentId, @AdminUserId Long adminId) {
        AdminContractOcrSourceViewResponse contractOcrSourceViewResponse =
                adminContractDocumentService.getSourceViewUrls(adminId, documentId);
        return ResponseEntity.ok(contractOcrSourceViewResponse);
    }

    /** @deprecated POST /v1/admin/contract-documents/{documentId}/registration에 검수값을 평탄한 본문으로 전달한다. */
    @Deprecated(forRemoval = false)
    @Operation(
            deprecated = true,
            description =
                    "POST /v1/admin/contract-documents/{documentId}/registration으로 전환합니다. values 래퍼 없이 검수값을 보내며 임차인 등록을 동기 완료합니다. OCR 실행 요청이 아닙니다.")
    @PostMapping("/documents/{documentId}/analysis-completion")
    public ResponseEntity<Void> completeAnalysis(
            @PathVariable UUID documentId,
            @Valid @RequestBody AdminContractOcrAnalysisCompletionRequest request,
            @AdminUserId Long adminId) {
        adminContractDocumentService.completeAnalysis(adminId, documentId, request.toCommand());
        return ResponseEntity.accepted().build();
    }

    /** @deprecated POST /v1/admin/contract-documents/{documentId}/rejection에 반려 사유를 전달한다. */
    @Deprecated(forRemoval = false)
    @Operation(
            deprecated = true,
            description =
                    "POST /v1/admin/contract-documents/{documentId}/rejection으로 전환하고 reason을 명시합니다. 기존 경로는 SOURCE_INVALID를 사용합니다.")
    @PostMapping("/documents/{documentId}/rejection")
    public ResponseEntity<Void> rejectAnalysis(@PathVariable UUID documentId, @AdminUserId Long adminId) {
        adminContractDocumentService.rejectAnalysis(adminId, documentId);
        return ResponseEntity.accepted().build();
    }

    /** @deprecated GET /v1/admin/contract-documents/{documentId}/draft를 사용한다. 새 경로의 보관 draft 부재는 204다. */
    @Deprecated(forRemoval = false)
    @Operation(
            deprecated = true,
            description =
                    "GET /v1/admin/contract-documents/{documentId}/draft로 전환합니다. 새 경로는 활성 보관 draft가 없으면 204를 반환합니다.")
    @GetMapping("/documents/{documentId}/draft")
    public ResponseEntity<AdminContractDraftHttpResponse> getDraft(
            @PathVariable UUID documentId, @AdminUserId Long adminId) {
        AdminContractOcrDraftResponse contractOcrDraftResponse =
                adminContractDocumentService.getDraft(adminId, documentId);
        return ResponseEntity.ok(AdminContractDraftHttpResponse.from(contractOcrDraftResponse));
    }

    /** @deprecated POST /v1/admin/contract-documents/{documentId}/registration에서 동일한 수동 등록 작업을 수행한다. */
    @Deprecated(forRemoval = false)
    @Operation(
            deprecated = true,
            description =
                    "POST /v1/admin/contract-documents/{documentId}/registration으로 전환합니다. 검수값을 평탄한 본문으로 전달하며 등록 재시도도 같은 경로를 사용합니다.")
    @PostMapping("/documents/{documentId}/registration-retry")
    public ResponseEntity<Void> retryRegistration(
            @PathVariable UUID documentId,
            @Valid @RequestBody AdminContractOcrAnalysisCompletionRequest request,
            @AdminUserId Long adminId) {
        adminContractDocumentService.completeAnalysis(adminId, documentId, request.toCommand());
        return ResponseEntity.accepted().build();
    }

    /** @deprecated 실패 문서는 새 검수 화면에서 직접 등록·반려한다. 이 경로의 수동 검수 복구는 선택 OCR 실행과 다르다. */
    @Deprecated(forRemoval = false)
    @Operation(
            deprecated = true,
            description =
                    "구 실패 문서를 수동 검수 대기로 돌리는 호환 API이며 OCR 재실행이 아닙니다. 신규 화면은 /v1/admin/contract-documents/{documentId} 조회 후 /registration 또는 /rejection으로 결정합니다. 저장소 보존 작업 회수는 POST /v1/admin/contract-uploads/storage-retries, 선택 OCR 실행은 POST /v1/admin/contract-documents/{documentId}/ocr-analyses를 사용합니다.")
    @PostMapping("/documents/{documentId}/analysis-retry")
    public ResponseEntity<Void> retryAnalysis(@PathVariable UUID documentId, @AdminUserId Long adminId) {
        adminContractDocumentService.retryAnalysis(adminId, documentId);
        return ResponseEntity.accepted().build();
    }
}
