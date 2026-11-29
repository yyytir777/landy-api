package com.landy.contractocr.application.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * S3에 저장되는 검토용 draft JSON의 최상위 schema다.
 *
 * <p>배포된 Lambda가 쓰고 사용자 경로(core)가 엄격하게 읽는 형식이며 직렬화 바이트가 draft checksum과 S3 key를 정한다.
 * 구성 요소와 검증 제약을 core {@code ContractDraftArtifact}와 같게 두고, 모르는 키를 내보내지 않는다.
 */
public record ContractOcrDraftArtifact(
        @NotNull @Valid ContractOcrDraftValues values,
        @NotNull @Size(max = 20) List<@Valid ContractOcrWarning> warnings) {

    public ContractOcrDraftArtifact {
        warnings = warnings == null ? null : List.copyOf(warnings);
    }
}
