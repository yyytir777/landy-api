package com.landy.contractocr.implementation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.ContractOcrArtifactScope;
import com.landy.contractocr.application.ContractOcrArtifactVerifier;
import com.landy.contractocr.application.ContractOcrNormalizedPageArtifact;
import com.landy.contractocr.application.ContractOcrSourceRef;
import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrJob;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.domain.type.ContractOcrAttemptStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

/** 현재 worker의 산출물을 잠금 밖에서 검증하고 recorder의 짧은 트랜잭션으로 완료를 확정한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyCompletion {

    private final ContractOcrLegacyCallbackReader contractOcrLegacyCallbackReader;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrSourceRepository contractOcrSourceRepository;
    private final ContractOcrArtifactVerifier contractOcrArtifactVerifier;
    private final ContractOcrDraftArtifactReader contractOcrDraftArtifactReader;
    private final ContractOcrLegacyMetrics contractOcrLegacyMetrics;
    private final ContractOcrLegacyCallbackRecorder contractOcrLegacyCallbackRecorder;

    /** 이전 worker의 호출 식별자와 현재 실행을 확인한 뒤 S3 산출물을 잠금 밖에서 검증한다. 유효한 결과만 recorder에 넘겨 재확인과 보존 요청을 커밋한다. */
    public void completeAnalysis(UUID attemptId, ContractOcrAnalysisCompletionCommand command) {
        ContractOcrLegacyAttempt attempt = contractOcrLegacyCallbackReader.loadAttempt(attemptId);
        if (!attempt.acceptsCallback(command.invocationId())) {
            contractOcrLegacyMetrics.recordIgnoredCallback("invocation_mismatch");
            return;
        }
        if (attempt.getStatus() != ContractOcrAttemptStatus.PROCESSING) {
            contractOcrLegacyMetrics.recordIgnoredCallback("attempt_not_processing");
            return;
        }
        ContractOcrDocument document = contractOcrLegacyCallbackReader.loadDocument(attempt.getDocumentPublicId());
        ContractOcrJob job = contractOcrLegacyCallbackReader.loadJob(attempt);
        if (!attemptId.equals(document.getCurrentAttemptPublicId())) {
            contractOcrLegacyMetrics.recordIgnoredCallback("stale_attempt");
            return;
        }

        // 산출물 경로는 위에서 현재 실행으로 확인한 attempt 기준이다. 검증 중 재시도가 시작되면 recorder가 잠금 아래에서 무시한다.
        ContractOcrArtifactScope scope = new ContractOcrArtifactScope(
                job.getUserId(),
                job.getJobPublicId().toString(),
                document.getDocumentPublicId().toString(),
                attemptId.toString(),
                sourcesInJob(job, document));
        // S3 artifact 검증과 draft 읽기는 트랜잭션 밖에서 수행해 DB 잠금 시간을 줄인다.
        List<ContractOcrNormalizedPageArtifact> normalizedPages = command.normalizedPages().stream()
                .map(page -> page.toArtifact())
                .toList();
        ContractOcrArtifactReference transcriptArtifact = command.transcript().toArtifact();
        ContractOcrArtifactReference draftArtifact = command.draft().toArtifact();
        contractOcrArtifactVerifier.verifyTextExtraction(scope, transcriptArtifact, normalizedPages);
        contractOcrArtifactVerifier.verifyLlm(scope, draftArtifact);
        ContractOcrDraftArtifact draft = contractOcrDraftArtifactReader.read(draftArtifact);

        List<ContractOcrArtifactReference> references = new ArrayList<>();
        references.add(transcriptArtifact);
        references.add(draftArtifact);
        normalizedPages.forEach(page -> references.add(page.artifact()));
        contractOcrLegacyCallbackRecorder.acceptCompletion(
                attemptId,
                command.invocationId(),
                draftArtifact,
                draft.warnings().size(),
                references);
    }

    /**
     * 사용자 경로의 업로드 스냅샷과 같은 기준으로 문서의 원본을 고른다. 문서는 job의 삭제되지 않은 문서여야 하고 아니면 문서 없음
     * 오류다. 원본은 job의 삭제되지 않은 원본 중 이 문서의 것을 순서대로 쓴다.
     */
    private List<ContractOcrSourceRef> sourcesInJob(ContractOcrJob job, ContractOcrDocument document) {
        UUID jobId = job.getJobPublicId();
        UUID documentId = document.getDocumentPublicId();
        boolean documentInJob =
                contractOcrDocumentRepository
                        .findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId)
                        .stream()
                        .anyMatch(candidate -> candidate.getDocumentPublicId().equals(documentId));
        if (!documentInJob) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND);
        }
        return contractOcrSourceRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(jobId).stream()
                .filter(source -> source.getDocumentPublicId().equals(documentId))
                .map(source ->
                        new ContractOcrSourceRef(source.getSourcePublicId().toString(), source.getSourceIndex()))
                .toList();
    }
}
