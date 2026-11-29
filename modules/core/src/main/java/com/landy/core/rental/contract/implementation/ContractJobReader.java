package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractUploadTarget;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.type.ContractSourceStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractJobListScope;
import com.landy.usecases.rental.contract.application.ContractJobPage;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;

/**
 * 소유 업로드 작업을 문서·원본과 함께 조회해 스냅샷으로 재구성하고 링크 발급 대상 원본을 확인한다.
 * 링크 대상 조회는 자체 읽기 트랜잭션을 열고, 나머지 조회는 호출자의 트랜잭션이 있으면 참여한다.
 */
@Component
@RequiredArgsConstructor
public class ContractJobReader {

    private final ContractJobRepository jobRepository;
    private final ContractDocumentRepository documentRepository;
    private final ContractSourceRepository sourceRepository;
    private final ContractWorkflowMapper mapper;
    private final Clock clock;

    /** 소유 업로드 작업과 인덱스 순서의 문서·원본을 모아 현재 상태를 재구성한다. */
    public ContractJobSnapshot loadOwnedJob(Long userId, UUID jobId) {
        ContractJob job = jobRepository
                .findByJobPublicIdAndUserIdAndDeletedAtIsNull(jobId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND));
        List<ContractDocument> documents =
                documentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId);
        List<ContractSource> sources =
                sourceRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(jobId);
        Map<UUID, List<ContractSource>> sourcesByDocument = groupSources(sources);
        return mapper.toJob(job, documents, sourcesByDocument);
    }

    /** 활성 여부에 따라 사용자 작업을 페이지로 읽고 선택된 작업에 대해서만 문서·원본을 조립한다. 입력 페이지는 1부터 시작한다. */
    public ContractJobPage getJobs(Long userId, ContractJobListScope scope, int page, int size) {
        PageRequest pageable = PageRequest.of(page - 1, size);
        Slice<ContractJob> slice = scope == ContractJobListScope.ACTIVE
                ? jobRepository.findActiveJobs(
                        userId, java.time.LocalDateTime.ofInstant(clock.instant(), java.time.ZoneOffset.UTC), pageable)
                : jobRepository.findAllByUserIdAndDeletedAtIsNullOrderByUpdatedAtDescContractJobIdDesc(
                        userId, pageable);
        // pagination은 job 행을 기준으로 유지하고, document/source는 선택된 job마다 aggregate snapshot으로 조립한다.
        List<ContractJobSnapshot> jobs = slice.getContent().stream()
                .map(job -> loadOwnedJob(userId, job.getJobPublicId()))
                .toList();
        return new ContractJobPage(jobs, slice.hasNext());
    }

    /** 링크 재발급 대상이 소유 작업에 속하며 아직 업로드 대기 중인 원본인지 확인한다. */
    private ContractUploadTarget getUploadTarget(Long userId, String jobId, String sourceId) {
        UUID jobPublicId = ContractIdentifiers.parse(jobId);
        ContractJobSnapshot job = loadOwnedJob(userId, jobPublicId);
        UUID sourcePublicId = ContractIdentifiers.parse(sourceId);
        ContractSource source = sourceRepository
                .findBySourcePublicIdAndUserIdAndDeletedAtIsNull(sourcePublicId, userId)
                .filter(candidate -> candidate.getJobPublicId().equals(jobPublicId))
                .filter(candidate -> candidate.getStatus() == ContractSourceStatus.AWAITING_UPLOAD)
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_SOURCE_NOT_FOUND));
        ContractSourceSnapshot sourceSnapshot = mapper.toSource(source);
        return ContractUploadTarget.of(job, sourceSnapshot);
    }

    /** PUT 발급과 완료 확인이 만료되거나 제출된 작업의 저장소에 접근하지 못하게 한다. */
    @Transactional(readOnly = true)
    public ContractUploadTarget getActiveUploadTarget(Long userId, String jobId, String sourceId) {
        ContractUploadTarget target = getUploadTarget(userId, jobId, sourceId);
        ContractJobSnapshot job = target.job();
        if (job.status() != ExternalContractJobStatus.UPLOADING
                || !job.expiresAt().isAfter(clock.instant())) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }
        return target;
    }

    /** 원본 목록을 문서별로 묶어 작업 스냅샷에서 각 문서의 파일 구성을 복원한다. */
    private Map<UUID, List<ContractSource>> groupSources(List<ContractSource> sources) {
        return sources.stream().collect(Collectors.groupingBy(ContractSource::getDocumentPublicId));
    }
}
