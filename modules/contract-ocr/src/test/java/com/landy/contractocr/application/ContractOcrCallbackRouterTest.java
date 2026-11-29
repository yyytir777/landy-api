package com.landy.contractocr.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrArtifactCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimCommand;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.implementation.ContractOcrAnalysisCallbackTarget;
import com.landy.contractocr.implementation.ContractOcrAnalysisCompletion;
import com.landy.contractocr.implementation.ContractOcrAnalysisManager;
import com.landy.contractocr.implementation.ContractOcrCallbackTargetSelector;
import com.landy.contractocr.implementation.ContractOcrLegacyCallbackRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyCallbackTarget;
import com.landy.contractocr.implementation.ContractOcrLegacyClaimRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyCompletion;

class ContractOcrCallbackRouterTest {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager = mock(ContractOcrAnalysisManager.class);
    private final ContractOcrAnalysisCompletion analyses = mock(ContractOcrAnalysisCompletion.class);
    private final ContractOcrLegacyClaimRecorder legacyClaims = mock(ContractOcrLegacyClaimRecorder.class);
    private final ContractOcrLegacyCompletion legacyCompletion = mock(ContractOcrLegacyCompletion.class);
    private final ContractOcrLegacyCallbackRecorder legacyRecorder = mock(ContractOcrLegacyCallbackRecorder.class);
    private final ContractOcrCallbackRouter router =
            new ContractOcrCallbackRouter(new ContractOcrCallbackTargetSelector(
                    contractOcrAnalysisManager,
                    new ContractOcrAnalysisCallbackTarget(contractOcrAnalysisManager, analyses),
                    new ContractOcrLegacyCallbackTarget(legacyClaims, legacyCompletion, legacyRecorder)));

    @Test
    void 새_분석은_legacy_문서상태_처리로_보내지_않는다() {
        UUID id = UUID.randomUUID();
        when(contractOcrAnalysisManager.ownsAttempt(id)).thenReturn(true);
        ContractOcrAnalysisCompletionCommand command = command();
        router.claim(id.toString(), new ContractOcrClaimCommand("invocation"));
        router.completeAnalysis(id.toString(), command);
        verify(contractOcrAnalysisManager).claim(id, "invocation");
        verify(analyses).complete(id, command);
        verifyNoInteractions(legacyClaims, legacyCompletion, legacyRecorder);
    }

    @Test
    void 배포전에_시작한_legacy_attempt는_기존_보존완료_경로를_유지한다() {
        UUID id = UUID.randomUUID();
        when(contractOcrAnalysisManager.ownsAttempt(id)).thenReturn(false);
        ContractOcrAnalysisCompletionCommand command = command();
        router.claim(id.toString(), new ContractOcrClaimCommand("invocation"));
        router.completeAnalysis(id.toString(), command);
        verify(legacyClaims).claim(id, "invocation");
        verify(legacyCompletion).completeAnalysis(id, command);
        verifyNoInteractions(analyses);
    }

    @Test
    void 새_분석_실패는_legacy_문서_상태를_변경하지_않는다() {
        UUID id = UUID.randomUUID();
        when(contractOcrAnalysisManager.ownsAttempt(id)).thenReturn(true);
        ContractOcrFailureCommand command =
                new ContractOcrFailureCommand(1, "invocation", ContractOcrFailureType.WORKER_TIMEOUT, true);
        router.fail(id.toString(), command);
        verify(contractOcrAnalysisManager).fail(id, "invocation", "WORKER_TIMEOUT");
        verifyNoInteractions(legacyClaims, legacyCompletion, legacyRecorder);
    }

    @Test
    void legacy_실패는_기존_재시도_상태_기록을_유지한다() {
        UUID id = UUID.randomUUID();
        when(contractOcrAnalysisManager.ownsAttempt(id)).thenReturn(false);
        ContractOcrFailureCommand command =
                new ContractOcrFailureCommand(1, "invocation", ContractOcrFailureType.WORKER_TIMEOUT, true);
        router.fail(id.toString(), command);
        verify(legacyRecorder).recordFailure(id, command);
        verifyNoInteractions(analyses, legacyClaims, legacyCompletion);
    }

    private ContractOcrAnalysisCompletionCommand command() {
        ContractOcrArtifactCommand artifact = new ContractOcrArtifactCommand("key", "version", "checksum");
        return new ContractOcrAnalysisCompletionCommand(
                1, "invocation", artifact, List.of(), artifact, "fp", "model", "prompt", "1");
    }
}
