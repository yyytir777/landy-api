package com.landy.contractocr.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.landy.contractocr.application.ContractOcrAnalysisSource;
import com.landy.contractocr.application.ContractOcrAnalysisTask;
import com.landy.contractocr.application.ContractOcrArtifactScope;
import com.landy.contractocr.application.ContractOcrArtifactVerifier;
import com.landy.contractocr.application.ContractOcrSourceRef;
import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrArtifactCommand;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

class ContractOcrAnalysisCompletionTest {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager = mock(ContractOcrAnalysisManager.class);
    private final ContractOcrArtifactVerifier verifier = mock(ContractOcrArtifactVerifier.class);
    private final ContractOcrDraftArtifactReader draftReader = mock(ContractOcrDraftArtifactReader.class);
    private final ContractOcrAnalysisCompletion completion =
            new ContractOcrAnalysisCompletion(contractOcrAnalysisManager, verifier, draftReader);

    @Test
    void 콜백은_new_analysis_id로_artifact를_검증하고_제안값_저장만_요청한다() {
        UUID analysisId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        String jobId = UUID.randomUUID().toString();
        String sourceId = UUID.randomUUID().toString();
        var task = new ContractOcrAnalysisTask(
                "1",
                analysisId.toString(),
                jobId,
                documentId.toString(),
                10L,
                20L,
                List.of(new ContractOcrAnalysisSource(
                        sourceId, 0, "source", "version", "checksum", "image/jpeg", 100)));
        when(contractOcrAnalysisManager.callbackTask(analysisId, "invocation")).thenReturn(Optional.of(task));
        var artifact = new ContractOcrArtifactCommand("draft", "version", "checksum");
        var command = new ContractOcrAnalysisCompletionCommand(
                1, "invocation", artifact, List.of(), artifact, "fingerprint", "model", "prompt", "1");
        var draft = new ContractOcrDraftArtifact(
                new ContractOcrDraftValues(null, null, null, null, null, null, null, null, null, null, null),
                List.of());
        when(draftReader.read(artifact.toArtifact())).thenReturn(draft);

        completion.complete(analysisId, command);

        var scope = ArgumentCaptor.forClass(ContractOcrArtifactScope.class);
        verify(verifier).verifyLlm(scope.capture(), eq(artifact.toArtifact()));
        // 배포된 worker는 analysisId를 attemptId 자리로 받아 실행별 경로에 산출물을 저장한다.
        assertThat(scope.getValue().attemptId()).isEqualTo(analysisId.toString());
        assertThat(scope.getValue().documentId()).isEqualTo(documentId.toString());
        assertThat(scope.getValue().jobId()).isEqualTo(jobId);
        assertThat(scope.getValue().userId()).isEqualTo(10L);
        assertThat(scope.getValue().sources()).containsExactly(new ContractOcrSourceRef(sourceId, 0));
        verify(verifier).verifyTextExtraction(any(), eq(artifact.toArtifact()), eq(List.of()));
        verify(contractOcrAnalysisManager).complete(analysisId, "invocation", draft);
    }

    @Test
    void 만료되거나_중복인_콜백은_S3를_다시_읽지_않는다() {
        UUID id = UUID.randomUUID();
        var artifact = new ContractOcrArtifactCommand("draft", "version", "checksum");
        var command = new ContractOcrAnalysisCompletionCommand(
                1, "old", artifact, List.of(), artifact, "fingerprint", "model", "prompt", "1");
        when(contractOcrAnalysisManager.callbackTask(id, "old")).thenReturn(Optional.empty());
        completion.complete(id, command);
        verifyNoInteractions(verifier, draftReader);
    }
}
