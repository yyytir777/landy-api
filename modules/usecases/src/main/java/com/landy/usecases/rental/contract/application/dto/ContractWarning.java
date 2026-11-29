package com.landy.usecases.rental.contract.application.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * LLM draft에서 사용자가 확인해야 할 필드 단위 warning이다.
 */
public record ContractWarning(
        @NotNull ContractDraftField field,
        @NotNull ContractWarningCode code,
        @NotBlank @Size(max = 300) String message) {}
