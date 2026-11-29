package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/** 정원과 건물 소유권을 확인한 뒤 업로드 작업·문서·원본 행과 저장 경로를 함께 만든다. 생성 멱등 영수증의 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class ContractJobAppender {

    private final UsageAllowanceManager usageAllowanceManager;

    private static final Duration UPLOAD_TTL = Duration.ofMinutes(45);
    private final ContractJobRepository jobRepository;
    private final ContractDocumentRepository documentRepository;
    private final ContractSourceRepository sourceRepository;
    private final PropertyRepository propertyRepository;
    private final ContractDocumentKeyFactory s3KeyFactory;
    private final ContractWorkflowMapper mapper;
    private final ContractIdGenerator idGenerator;
    private final ContractAdmissionChecker contractAdmissionChecker;
    private final Clock clock;

    /** 사용자 정원과 건물 소유권을 확인한 뒤 업로드 작업·문서·원본을 함께 생성한다. 작업의 업로드 기한은 45분으로 두고 원본별 식별자와 저장 경로를 마련한다. */
    public ContractJobSnapshot createJob(Long userId, CreateContractJobCommand command, UUID jobId) {
        usageAllowanceManager.requireCapacity(
                userId, UsageFeature.CONTRACT_REGISTRATION, command.documents().size());
        contractAdmissionChecker.assertCanCreate(userId);
        validatePropertyOwner(userId, command.propertyId());
        Instant now = clock.instant();
        ContractJob newJob = ContractJob.create(jobId, userId, command.propertyId(), now, now.plus(UPLOAD_TTL));
        ContractJob job = jobRepository.save(newJob);
        List<ContractDocument> documents = new ArrayList<>();
        List<ContractSource> sources = new ArrayList<>();
        // 한 계약서(document)는 여러 이미지(source)로 구성되므로 두 계층의 ID와 업로드 키를 함께 만든다.
        for (int documentIndex = 0; documentIndex < command.documents().size(); documentIndex++) {
            CreateContractDocumentCommand documentCommand = command.documents().get(documentIndex);
            UUID documentId = idGenerator.generateUuid();
            ContractDocument document =
                    ContractDocument.create(documentId, jobId, userId, command.propertyId(), documentIndex);
            documents.add(document);
            for (CreateContractSourceCommand sourceCommand : documentCommand.sources()) {
                UUID sourceId = idGenerator.generateUuid();
                String sourceKey = s3KeyFactory.originalSource(
                        userId, jobId.toString(), documentId.toString(), sourceId.toString());
                ContractSource source = ContractSource.awaitingUpload(
                        sourceId,
                        documentId,
                        jobId,
                        userId,
                        sourceCommand.sourceIndex(),
                        sourceCommand.contentType(),
                        sourceCommand.contentLength(),
                        sourceCommand.checksumSha256(),
                        sourceKey);
                sources.add(source);
            }
        }
        documentRepository.saveAll(documents);
        sourceRepository.saveAll(sources);
        Map<UUID, List<ContractSource>> sourcesByDocument = groupSources(sources);
        return mapper.toJob(job, documents, sourcesByDocument);
    }

    /** 계약서를 다른 사용자의 건물에 연결하지 못하도록 활성 건물의 소유자를 확인한다. */
    private void validatePropertyOwner(Long userId, Long propertyId) {
        propertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .filter(property -> property.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
    }

    /** 생성한 원본을 문서별로 묶어 여러 문서가 있는 업로드 응답에서도 원본 소속을 유지한다. */
    private Map<UUID, List<ContractSource>> groupSources(List<ContractSource> sources) {
        return sources.stream().collect(Collectors.groupingBy(ContractSource::getDocumentPublicId));
    }
}
