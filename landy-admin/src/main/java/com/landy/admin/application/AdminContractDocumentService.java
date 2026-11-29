package com.landy.admin.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminContractDocumentDecisionResponse;
import com.landy.admin.application.dto.AdminContractDocumentDraftResponse;
import com.landy.admin.application.dto.AdminContractDocumentFilesResponse;
import com.landy.admin.application.dto.AdminContractDocumentListResponse;
import com.landy.admin.application.dto.AdminContractDocumentResponse;
import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.application.dto.AdminContractOcrAnalysisCompletionCommand;
import com.landy.admin.application.dto.AdminContractOcrDocumentListResponse;
import com.landy.admin.application.dto.AdminContractOcrDocumentSummary;
import com.landy.admin.application.dto.AdminContractOcrDraftResponse;
import com.landy.admin.application.dto.AdminContractOcrSourceViewResponse;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.application.dto.AdminRegisterContractDocumentCommand;
import com.landy.admin.application.dto.AdminRejectContractDocumentCommand;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminContractDecisionRecorder;
import com.landy.admin.implementation.AdminContractDocumentReader;
import com.landy.admin.implementation.AdminContractDraftReader;
import com.landy.admin.implementation.AdminContractManualRegistration;
import com.landy.admin.implementation.AdminContractRetryRequester;
import com.landy.admin.implementation.AdminContractSourceViewReader;
import com.landy.admin.implementation.AdminContractUploadStatusReader;

/**
 * 새 문서 검수와 기존 contract-ocr 관리 API를 함께 조립한다. 등록·반려는 관리자 결정 작업이 관리자 임차인 등록과 contract-ocr의
 * 집계·결과 알림·파일 작업을 조립한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminContractDocumentService {

    private final AdminContractDocumentReader adminContractDocumentReader;
    private final AdminContractSourceViewReader adminContractSourceViewReader;
    private final AdminContractManualRegistration adminContractManualRegistration;
    private final AdminContractDecisionRecorder adminContractDecisionRecorder;
    private final AdminContractUploadStatusReader adminContractUploadStatusReader;
    private final AdminContractRetryRequester adminContractRetryRequester;
    private final AdminContractDraftReader adminContractDraftReader;

    /** 새 계약서 상세 화면에 문서의 검수 결과와 연결된 임차인 정보를 제공한다. */
    @Transactional(readOnly = true)
    public AdminContractDocumentResponse detail(UUID documentId) {
        AdminContractOcrDocumentSummary document = adminContractDocumentReader.getDocument(documentId);
        return AdminContractDocumentResponse.from(document);
    }

    /** 관리자 열람 기록을 남긴 뒤 업로드가 확인된 원본의 임시 URL을 새 문서 API 형식으로 제공한다. */
    public AdminContractDocumentFilesResponse files(Long adminId, UUID documentId) {
        AdminContractOcrSourceViewResponse sourceViews =
                adminContractSourceViewReader.getSourceViewUrls(adminId, documentId);
        return AdminContractDocumentFilesResponse.from(sourceViews);
    }

    /** 활성 보관 draft가 있을 때만 검수 입력을 제공한다. 문서 없음과 저장소 실패는 draft 부재로 바꾸지 않는다. */
    public Optional<AdminContractDocumentDraftResponse> findDraft(Long adminId, UUID documentId) {
        return adminContractDraftReader.findDraft(adminId, documentId);
    }

    /** 검수와 임차인 등록을 동기 완료한 뒤 현재 업로드 묶음의 결정 상태를 돌려준다. */
    public AdminContractDocumentDecisionResponse register(
            Long adminId, UUID documentId, AdminRegisterContractDocumentCommand command) {
        AdminContractRegistrationResult registrationResult = adminContractManualRegistration.complete(
                adminId, documentId, command.values(), command.propertySelection(), command.allowContractOverlap());
        String uploadStatus = adminContractUploadStatusReader.read(documentId);
        return new AdminContractDocumentDecisionResponse(
                documentId, "REGISTERED", registrationResult.tenantId(), uploadStatus, registrationResult.propertyId());
    }

    /** 반려 사유를 공용 검수 작업에 전달하고, 처리 후 업로드 묶음의 결정 상태를 반환한다. */
    public AdminContractDocumentDecisionResponse reject(
            Long adminId, UUID documentId, AdminRejectContractDocumentCommand command) {
        rejectDocument(adminId, documentId, command.reason(), command.notifyUser(), command.notificationMessage());
        String uploadStatus = adminContractUploadStatusReader.read(documentId);
        return AdminContractDocumentDecisionResponse.of(documentId, "REJECTED", null, uploadStatus);
    }

    // 기존 /contract-ocr HTTP 계약도 같은 검수 업무 단계를 사용한다.
    /**
     * 검수 대기(pending) = 아직 REGISTERED/DISCARDED 결정이 나지 않은 문서, 오래 기다린 순.
     * REVIEW_REQUIRED 폴백과 RETRYABLE_FAILED도 관리자가 후속 조치할 수 있게 같은 탭에 둔다.
     * 완료(completed) = 결정이 REGISTERED/DISCARDED로 끝난 문서, 최신순.
     */
    @Transactional(readOnly = true)
    public AdminContractOcrDocumentListResponse getDocuments(String status, int page, int size) {
        return adminContractDocumentReader.getDocuments(status, null, page, size);
    }

    /**
     * 완료 문서 열람 화면이 새로고침·딥링크로 진입해도 상태와 연결된 임차인을 알 수 있게 단건 조회를 제공한다.
     */
    @Transactional(readOnly = true)
    public AdminContractOcrDocumentSummary getDocument(UUID documentId) {
        return adminContractDocumentReader.getDocument(documentId);
    }

    /**
     * 업로드가 확인된 원본만 노출하며, presigned URL은 짧은 TTL로 발급한다.
     */
    public AdminContractOcrSourceViewResponse getSourceViewUrls(Long adminUserId, UUID documentId) {
        return adminContractSourceViewReader.getSourceViewUrls(adminUserId, documentId);
    }

    /**
     * 기존 분석 완료·등록 재시도 API 요청을 같은 수동 검수·임차인 등록 작업에 연결한다.
     * 자동 등록에 실패한(폴백) 문서를 값을 고쳐 다시 등록할 때도 이 경로를 쓴다. 선택적 OCR 실행을 요청하는 메서드는 아니다.
     */
    public void completeAnalysis(Long adminUserId, UUID documentId, AdminContractOcrAnalysisCompletionCommand command) {
        adminContractManualRegistration.complete(adminUserId, documentId, command.values());
    }

    /** 기존 반려 API의 사유 없는 요청을 원본 부적합 사유로 종결해 HTTP 호환성을 유지한다. */
    public void rejectAnalysis(Long adminUserId, UUID documentId) {
        rejectDocument(adminUserId, documentId, "SOURCE_INVALID", true);
    }

    /** RETRYABLE_FAILED 문서의 복구 책임을 사용자 앱 대신 관리자 검수 흐름이 맡는다. */
    public void retryAnalysis(Long adminUserId, UUID documentId) {
        adminContractRetryRequester.requestReviewRetry(adminUserId, documentId);
    }

    /**
     * 폴백 문서 재등록 화면의 프리필용으로 직전 제출 draft를 반환한다.
     * draft에도 임차인 개인정보(이름·연락처)가 담기므로 원본 열람과 동일하게 접근 로그를 남긴다.
     */
    public AdminContractOcrDraftResponse getDraft(Long adminUserId, UUID documentId) {
        return adminContractDraftReader.getDraft(adminUserId, documentId);
    }

    /** 반려 사유의 기본 형식을 검사한 뒤 관리자 결정 작업으로 확정하고 관리자 식별자를 감사 로그에 남긴다. 관리자 권한은 진입점에서 확인한다. */
    private void rejectDocument(Long adminUserId, UUID documentId, String reason, boolean notifyUser) {
        rejectDocument(adminUserId, documentId, reason, notifyUser, null);
    }

    private void rejectDocument(
            Long adminUserId, UUID documentId, String reason, boolean notifyUser, String notificationMessage) {
        if (reason == null || reason.isBlank() || reason.length() > 100) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
        adminContractDecisionRecorder.reject(documentId, reason, notifyUser, notificationMessage);
        log.info("[ContractReview] 계약서 거절: adminUserId={}, documentId={}", adminUserId, documentId);
    }

    @Transactional(readOnly = true)
    public AdminContractDocumentListResponse list(
            String status, UUID uploadId, AdminContractDocumentSearchCriteria search, int page, int size) {
        AdminContractOcrDocumentListResponse documents =
                adminContractDocumentReader.getUploadDocuments(status, uploadId, search, page, size);
        return AdminContractDocumentListResponse.from(documents);
    }

    @Transactional(readOnly = true)
    public AdminContractDocumentListResponse list(
            String status, UUID uploadId, AdminContractDocumentSearchCriteria search, int page, int size, Sort sort) {
        return AdminContractDocumentListResponse.from(
                adminContractDocumentReader.getUploadDocuments(status, uploadId, search, page, size, sort));
    }
}
