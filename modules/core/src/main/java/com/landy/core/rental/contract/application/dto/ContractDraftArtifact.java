package com.landy.core.rental.contract.application.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractWarning;

/**
 * S3에 저장되는 검토용 draft JSON의 최상위 schema다.
 */
public record ContractDraftArtifact(
        @NotNull @Valid ContractDraftValues values,
        @NotNull @Size(max = 20) List<@Valid ContractWarning> warnings) {

    public ContractDraftArtifact {
        warnings = warnings == null ? null : List.copyOf(warnings);
    }
}
