package com.landy.core.rental.contract.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/** 업로드 구성을 검증하고 같은 멱등 요청에 같은 리소스를 반환하도록 짧은 저장 트랜잭션을 조립한다. */
@Component
@RequiredArgsConstructor
public class ContractJobCreationProcessor {

    private final ContractJobReader contractJobReader;
    private final ContractJobAppender contractJobAppender;
    private final ContractIdGenerator contractIdGenerator;
    private final ContractRequestHasher contractRequestHasher;
    private final ContractIdempotencyExecutor contractIdempotencyExecutor;
    private final ContractRequestValidator contractRequestValidator;

    /** 동일 사용자·키·입력은 처음 만든 작업을 재생하며, 서명 발급 전에 저장 트랜잭션을 끝낸다. */
    public ContractJobSnapshot create(Long userId, String idempotencyKey, CreateContractJobCommand command) {
        contractRequestValidator.validate(command);
        UUID jobId = contractIdGenerator.generateUuid();
        String payloadHash = contractRequestHasher.hashPayload(command);
        return contractIdempotencyExecutor.execute(
                "JOB_CREATE",
                userId,
                idempotencyKey,
                payloadHash,
                jobId,
                () -> contractJobAppender.createJob(userId, command, jobId),
                resourceId -> contractJobReader.loadOwnedJob(userId, resourceId));
    }
}
