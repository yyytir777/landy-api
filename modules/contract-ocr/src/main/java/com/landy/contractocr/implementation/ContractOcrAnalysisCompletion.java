package com.landy.contractocr.implementation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.ContractOcrAnalysisTask;
import com.landy.contractocr.application.ContractOcrArtifactScope;
import com.landy.contractocr.application.ContractOcrArtifactVerifier;
import com.landy.contractocr.application.ContractOcrNormalizedPageArtifact;
import com.landy.contractocr.application.ContractOcrSourceRef;
import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

/** pinned 원본과 analysis 전용 prefix를 검증하고 제안값만 기록한다. 문서 등록 상태를 바꾸지 않는다. */
@Component
@RequiredArgsConstructor
public class ContractOcrAnalysisCompletion {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager;
    private final ContractOcrArtifactVerifier artifactVerifier;
    private final ContractOcrDraftArtifactReader draftReader;

    /** 유효한 invocation인지 확인한 뒤 요청에 고정된 원본과 산출물 경로를 검증해 draft 제안값만 저장한다. S3 검증 뒤 저장 단계에서 callback 수락 조건을 다시 확인한다. */
    public void complete(UUID analysisId, ContractOcrAnalysisCompletionCommand command) {
        Optional<ContractOcrAnalysisTask> candidate =
                contractOcrAnalysisManager.callbackTask(analysisId, command.invocationId());
        if (candidate.isEmpty()) {
            return;
        }
        ContractOcrAnalysisTask task = candidate.get();
        List<ContractOcrSourceRef> sources = task.sources().stream()
                .map(source -> new ContractOcrSourceRef(source.sourceId(), source.sourceIndex()))
                .toList();
        // 배포된 worker는 analysisId를 기존 attemptId 자리로 받아 같은 실행별 경로에 산출물을 저장한다.
        ContractOcrArtifactScope scope =
                new ContractOcrArtifactScope(task.userId(), task.jobId(), task.documentId(), task.attemptId(), sources);
        ContractOcrArtifactReference transcript = command.transcript().toArtifact();
        List<ContractOcrNormalizedPageArtifact> normalizedPages = command.normalizedPages().stream()
                .map(page -> page.toArtifact())
                .toList();
        artifactVerifier.verifyTextExtraction(scope, transcript, normalizedPages);
        ContractOcrArtifactReference draftArtifact = command.draft().toArtifact();
        artifactVerifier.verifyLlm(scope, draftArtifact);
        ContractOcrDraftArtifact draft = draftReader.read(draftArtifact);
        contractOcrAnalysisManager.complete(analysisId, command.invocationId(), draft);
    }
}
