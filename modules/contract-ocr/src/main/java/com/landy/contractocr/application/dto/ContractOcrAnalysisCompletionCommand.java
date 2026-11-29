package com.landy.contractocr.application.dto;

import java.util.List;

/** Lambda worker가 OCR과 LLM을 모두 끝낸 뒤 callback으로 전달하는 완료 결과다. */
public record ContractOcrAnalysisCompletionCommand(
        int schemaVersion,
        String invocationId,
        ContractOcrArtifactCommand transcript,
        List<ContractOcrNormalizedPageCommand> normalizedPages,
        ContractOcrArtifactCommand draft,
        String inputFingerprint,
        String model,
        String promptVersion,
        String draftSchemaVersion) {

    public ContractOcrAnalysisCompletionCommand {
        normalizedPages = List.copyOf(normalizedPages);
    }
}
