package com.landy.core.rental.contract.application;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractIdentifiers;
import com.landy.core.rental.contract.implementation.ContractJobCreationProcessor;
import com.landy.core.rental.contract.implementation.ContractJobReader;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractSourceVersionValidator;
import com.landy.core.rental.contract.implementation.ContractSubmissionWriter;
import com.landy.core.rental.contract.implementation.ContractUploadCompletionReader;
import com.landy.core.rental.contract.implementation.ContractUploadLinkIssuer;
import com.landy.usecases.rental.contract.application.ContractJobListScope;
import com.landy.usecases.rental.contract.application.ContractJobPage;
import com.landy.usecases.rental.contract.application.ContractJobUseCase;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadCompletionResponse;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/** 계약서 업로드 작업의 생성·조회·링크 발급·제출을 조립한다. 제출은 멱등 재생 후 원본을 검증하고 저장 작업의 짧은 트랜잭션으로 확정한다. */
@Service
@RequiredArgsConstructor
public class ContractJobService implements ContractJobUseCase {

    private final ContractJobReader contractJobReader;
    private final ContractJobCreationProcessor contractJobCreationProcessor;
    private final ContractRequestHasher contractRequestHasher;
    private final ContractIdempotencyExecutor contractIdempotencyExecutor;
    private final ContractUploadLinkIssuer contractUploadLinkIssuer;
    private final ContractSubmissionWriter contractSubmissionWriter;
    private final ContractSourceVersionValidator contractSourceVersionValidator;
    private final ContractUploadCompletionReader contractUploadCompletionReader;

    /** 업로드 구성을 검증하고 멱등 생성 트랜잭션이 끝난 뒤 PUT descriptor를 발급한다. */
    @Override
    public ContractJobCreationResult createPutJob(
            Long userId, String idempotencyKey, CreateContractJobCommand command) {
        ContractJobSnapshot job = contractJobCreationProcessor.create(userId, idempotencyKey, command);
        return contractUploadLinkIssuer.issuePutForCreation(job);
    }

    @Transactional(readOnly = true)
    @Override
    public ContractJobSnapshot getJob(Long userId, String jobId) {
        UUID parsedJobId = ContractIdentifiers.parse(jobId);
        return contractJobReader.loadOwnedJob(userId, parsedJobId);
    }

    @Transactional(readOnly = true)
    @Override
    public ContractJobPage getJobs(Long userId, ContractJobListScope scope, int page, int size) {
        return contractJobReader.getJobs(userId, scope, page, size);
    }

    /** 활성 작업의 소유 파일을 읽은 뒤 외부 서명 처리는 DB 트랜잭션 밖에서 실행한다. */
    @Override
    public ContractUploadDescriptor refreshPutUploadDescriptor(Long userId, String jobId, String sourceId) {
        ContractUploadTarget target = contractJobReader.getActiveUploadTarget(userId, jobId, sourceId);
        return contractUploadLinkIssuer.issuePut(target);
    }

    /** 업로드 성공 응답 유실을 복구하도록 원본을 확인하고 submit에 전달할 버전을 반환한다. */
    @Override
    public ContractUploadCompletionResponse completeUpload(Long userId, String jobId, String sourceId) {
        ContractUploadTarget target = contractJobReader.getActiveUploadTarget(userId, jobId, sourceId);
        return contractUploadCompletionReader.read(target);
    }

    private ContractJobSnapshot commit(
            Long userId, String jobIdValue, String idempotencyKey, CommitContractJobCommand command) {
        UUID jobId = ContractIdentifiers.parse(jobIdValue);
        CommitIdempotencyPayload idempotencyPayload = new CommitIdempotencyPayload(jobId, command);
        String payloadHash = contractRequestHasher.hashPayload(idempotencyPayload);
        // 이미 처리된 요청은 S3 객체를 다시 검증하지 않고 저장된 결과를 즉시 재생한다.
        Optional<ContractJobSnapshot> committedJobReplay = contractIdempotencyExecutor.replayIfPresent(
                "JOB_COMMIT",
                userId,
                idempotencyKey,
                payloadHash,
                resourceId -> contractJobReader.loadOwnedJob(userId, resourceId));
        if (committedJobReplay.isPresent()) {
            return committedJobReplay.get();
        }
        ContractJobSnapshot jobSnapshot = contractJobReader.loadOwnedJob(userId, jobId);
        Map<String, String> versionsBySourceId = contractSourceVersionValidator.verifyForCommit(jobSnapshot, command);

        return contractIdempotencyExecutor.execute(
                "JOB_COMMIT",
                userId,
                idempotencyKey,
                payloadHash,
                jobId,
                () -> contractSubmissionWriter.commit(userId, jobId, versionsBySourceId),
                resourceId -> contractJobReader.loadOwnedJob(userId, resourceId));
    }

    @Override
    public ContractJobSnapshot submit(
            Long userId, String jobIdValue, String idempotencyKey, CommitContractJobCommand command) {
        UUID jobId = ContractIdentifiers.parse(jobIdValue);
        ContractJobSnapshot submittedJobSnapshot = contractJobReader.loadOwnedJob(userId, jobId);
        if (contractSourceVersionValidator.isSubmittedReplay(submittedJobSnapshot, command)) {
            return submittedJobSnapshot;
        }
        return commit(userId, jobIdValue, idempotencyKey, command);
    }

    private record CommitIdempotencyPayload(UUID jobId, CommitContractJobCommand command) {}
}
