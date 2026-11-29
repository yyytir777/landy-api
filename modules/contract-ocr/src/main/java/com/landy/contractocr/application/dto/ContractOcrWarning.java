package com.landy.contractocr.application.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.contractocr.domain.type.ContractOcrDraftField;
import com.landy.contractocr.domain.type.ContractOcrWarningCode;

/**
 * 초안에서 사용자가 확인해야 할 필드 단위 warning이다. S3 draft JSON과 관리자 응답의 {@code warnings[]} 형태이므로 구성 요소와
 * 검증 제약을 공개 계약(usecases {@code ContractWarning})과 같게 둔다.
 */
public record ContractOcrWarning(
        @NotNull ContractOcrDraftField field,
        @NotNull ContractOcrWarningCode code,
        @NotBlank @Size(max = 300) String message) {}
