package com.landy.usecases.rental.contract.application;

import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadCompletionResponse;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/** 본인 계약서 업로드 작업의 생성·조회·업로드 링크 갱신·제출을 제공하는 공개 계약이다. */
public interface ContractJobUseCase {

    /** 생성 멱등성 영수증과 함께 계약서 업로드 작업을 만들고 PUT 링크를 발급한다. */
    ContractJobCreationResult createPutJob(Long userId, String idempotencyKey, CreateContractJobCommand command);

    /** 요청자 소유 업로드 작업의 문서와 원본을 하나의 조회 결과로 제공한다. */
    ContractJobSnapshot getJob(Long userId, String jobId);

    /** 사용자의 활성 또는 전체 업로드 목록을 작업 단위로 페이징해 조회한다. */
    ContractJobPage getJobs(Long userId, ContractJobListScope scope, int page, int size);

    /** 소유권·업로드 대기·만료를 확인한 뒤 트랜잭션 밖에서 PUT 링크를 발급한다. */
    ContractUploadDescriptor refreshPutUploadDescriptor(Long userId, String jobId, String sourceId);

    /** 업로드 성공 응답 유실 시에도 저장소에서 원본을 검증하고 제출에 사용할 버전을 복구한다. */
    ContractUploadCompletionResponse completeUpload(Long userId, String jobId, String sourceId);

    /** 이미 제출한 동일 파일 버전 집합은 현재 상태로 재생하며, 최초 제출은 원본 버전 검증 후 상태와 멱등 영수증을 확정한다. */
    ContractJobSnapshot submit(Long userId, String jobIdValue, String idempotencyKey, CommitContractJobCommand command);
}
