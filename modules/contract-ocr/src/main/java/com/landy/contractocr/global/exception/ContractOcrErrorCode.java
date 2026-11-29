package com.landy.contractocr.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 계약서 OCR 업무(관리자 검수, 이전 worker 파이프라인, 선택 분석)가 내는 {@code CONTRACT_OCR_*} 오류다.
 *
 * <p>선택 분석 전용 오류와 함께, 지금 이 경로들이 공용 {@code ErrorCode}로 내는 계약서 오류도 같은 상수 이름·기본 메시지로
 * 복제해 소유한다. problem type이 상수 이름에서 나오므로 공용 오류와 다르게 두면 관리자·worker HTTP 계약이 바뀐다. 오류 식별자와
 * 기본 메시지만 소유하고, HTTP 상태·problem type은 이 경로를 제공하는 landy-admin이 기존 계약 그대로 매핑한다.
 */
@Getter
@RequiredArgsConstructor
public enum ContractOcrErrorCode {

    // 계약서 조회·작업 상태
    CONTRACT_OCR_JOB_NOT_FOUND("계약서 분석 작업을 찾을 수 없습니다."),
    CONTRACT_OCR_DOCUMENT_NOT_FOUND("계약서 분석 대상을 찾을 수 없습니다."),
    CONTRACT_OCR_SOURCE_NOT_FOUND("계약서 원본을 찾을 수 없습니다."),
    CONTRACT_OCR_JOB_NOT_COMMITTABLE("현재 상태에서는 계약서 분석을 시작할 수 없습니다."),

    // 접수·재시도 (접수 포화는 Retry-After와 함께 응답한다)
    CONTRACT_OCR_ADMISSION_CLOSED("계약서 분석 접수가 일시 중단되었습니다."),
    CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED("계약서 분석 대기 용량이 가득 찼습니다."),
    CONTRACT_OCR_IDEMPOTENCY_CONFLICT("같은 요청 키에 다른 계약서 분석 요청이 사용되었습니다."),
    CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE("현재 상태에서는 계약서 분석을 재시도할 수 없습니다."),
    CONTRACT_OCR_RETRY_NOT_READY("계약서 분석을 아직 재시도할 수 없습니다."),

    // 보관본·초안·등록 (저장소 장애는 Retry-After와 함께 응답한다)
    CONTRACT_OCR_STORAGE_UNAVAILABLE("계약서 분석 저장소를 일시적으로 사용할 수 없습니다."),
    CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND("보관된 계약서를 찾을 수 없습니다."),
    CONTRACT_OCR_DRAFT_NOT_AVAILABLE("현재 상태에서는 계약서 초안을 조회하거나 수정할 수 없습니다."),
    CONTRACT_OCR_DRAFT_REVISION_CONFLICT("계약서 초안 revision이 충돌했습니다."),
    CONTRACT_OCR_DRAFT_INVALID("계약서 초안 값이 올바르지 않습니다."),
    CONTRACT_OCR_REGISTRATION_NOT_ALLOWED("현재 상태에서는 계약서로 임차인을 등록할 수 없습니다."),

    // 선택 분석·worker 산출물
    CONTRACT_OCR_ARTIFACT_INVALID("계약서 분석 결과 파일을 확인할 수 없습니다."),
    CONTRACT_OCR_ANALYSIS_DISABLED("계약서 OCR 분석 기능이 비활성화되어 있습니다."),
    CONTRACT_OCR_ANALYSIS_NOT_ALLOWED("현재 계약서는 OCR 분석을 요청할 수 없습니다.");

    private final String message;
}
