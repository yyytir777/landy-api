package com.landy.core.rental.contract.implementation;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CommitContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;

/**
 * 제출 원본 집합이 작업 구성과 정확히 맞는지 검증한다.
 * S3 버전 확인은 DB 잠금을 잡지 않도록 쓰기 트랜잭션 밖에서 호출하는 것을 전제로 한다.
 */
@Component
@RequiredArgsConstructor
public class ContractSourceVersionValidator {

    private final ContractSourceVerifier sourceVerifier;

    /** S3 검증은 호출자의 멱등 replay 이후, 쓰기 트랜잭션 이전에 실행한다. */
    public Map<String, String> verifyForCommit(ContractJobSnapshot job, CommitContractJobCommand command) {
        if (job.status() != ExternalContractJobStatus.UPLOADING) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }
        Map<String, String> versions = validateAndMap(job, command);
        sourceVerifier.verifyAll(job, versions);
        return versions;
    }

    /** 이미 제출된 동일 파일 집합은 S3 접근 없이 재생하되 다른 버전으로 덮어쓰지 않는다. */
    public boolean isSubmittedReplay(ContractJobSnapshot job, CommitContractJobCommand command) {
        if (job.status() == ExternalContractJobStatus.UPLOADING) {
            return false;
        }
        Map<String, String> versions = validateAndMap(job, command);
        boolean unchanged = job.documents().stream()
                .flatMap(document -> document.sources().stream())
                .allMatch(source -> Objects.equals(source.objectVersionId(), versions.get(source.sourceId())));
        if (!unchanged) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }
        return true;
    }

    /** 제출 원본이 작업의 파일 집합과 정확히 일치하는지 확인한다. 누락·중복·미등록 파일과 빈 버전을 거부해 검증 대상과 저장 대상을 맞춘다. */
    public Map<String, String> validateAndMap(ContractJobSnapshot job, CommitContractJobCommand command) {
        // 누락·미등록·중복 source를 모두 거부해 검증한 S3 version 집합과 job 구성을 정확히 맞춘다.
        Map<String, String> expectedSources = job.documents().stream()
                .flatMap(document -> document.sources().stream())
                .map(source -> source.sourceId())
                .collect(Collectors.toMap(Function.identity(), Function.identity()));
        if (command == null || command.sources().size() != expectedSources.size()) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
        }
        Map<String, String> versionsBySourceId = command.sources().stream()
                .collect(Collectors.toMap(
                        CommitContractSourceCommand::sourceId,
                        CommitContractSourceCommand::versionId,
                        (left, right) -> {
                            throw BusinessException.of(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
                        }));
        for (String sourceId : expectedSources.keySet()) {
            String versionId = versionsBySourceId.get(sourceId);
            if (versionId == null || versionId.isBlank()) {
                throw BusinessException.of(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
            }
        }
        return versionsBySourceId;
    }
}
