package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.ContractOcrAnalysisSource;
import com.landy.contractocr.application.ContractOcrAnalysisTask;
import com.landy.contractocr.application.dto.ContractOcrAnalysisResponse;
import com.landy.contractocr.application.dto.ContractOcrClaimDecision;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrAnalysis;
import com.landy.contractocr.domain.entity.ContractOcrAnalysisDocument;
import com.landy.contractocr.domain.entity.ContractOcrAnalysisOwner;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.domain.event.ContractOcrAnalysisRequestedEvent;
import com.landy.contractocr.domain.type.ContractOcrAnalysisState;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.domain.type.ContractOcrSourceStatus;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisOwnerRepository;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisRepository;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;

/**
 * 선택 OCR 분석 한 건의 수명주기(요청 준비·소유 판별·발송·선점·성공/실패 전이)를 소유한다.
 * 각 단계는 짧은 DB 트랜잭션으로 확정하며 외부 호출을 포함하지 않는다. 잠금은 문서 → 분석 순서를 따른다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrAnalysisManager {

    private final ContractOcrAnalysisRepository contractOcrAnalysisRepository;
    private final ContractOcrAnalysisDocumentRepository contractOcrAnalysisDocumentRepository;
    private final ContractOcrAnalysisOwnerRepository contractOcrAnalysisOwnerRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrSourceRepository contractOcrSourceRepository;
    private final ContractOcrAnalysisProperties contractOcrAnalysisProperties;
    private final ObjectMapper objectMapper;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    private final ApplicationEventPublisher applicationEventPublisher;

    /** 같은 문서의 동시 클릭은 한 실행으로 합쳐 유료 분석을 중복 제출하지 않는다. 외부 실행은 커밋 뒤 listener가 DB를 다시 읽어 제출한다. */
    @Transactional
    public ContractOcrAnalysisResponse prepare(Long adminUserId, UUID documentId) {
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        if (document.getDecisionStatus() != ContractOcrDecisionStatus.PENDING || !document.isAnalysisTerminal()) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_NOT_ALLOWED);
        }
        Instant now = clock.instant();
        Optional<ContractOcrAnalysis> latestAnalysis =
                contractOcrAnalysisRepository
                        .findFirstByDocumentPublicIdAndDeletedAtIsNullOrderByContractOcrAnalysisIdDesc(documentId);
        if (latestAnalysis.isPresent() && latestAnalysis.get().isRunning(now)) {
            return readAnalysisResponse(latestAnalysis.get());
        }
        List<ContractOcrSource> committedSources =
                contractOcrSourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(
                        documentId);
        if (committedSources.isEmpty()
                || committedSources.size() > 6
                || committedSources.stream()
                        .anyMatch(source -> source.getStatus() != ContractOcrSourceStatus.COMMITTED
                                || source.getObjectVersionId() == null
                                || source.getObjectVersionId().isBlank())) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_NOT_ALLOWED);
        }
        UUID analysisId = UUID.randomUUID();
        List<ContractOcrAnalysisSource> analysisSources = committedSources.stream()
                .map(source -> new ContractOcrAnalysisSource(
                        source.getSourcePublicId().toString(),
                        source.getSourceIndex(),
                        source.getObjectKey(),
                        source.getObjectVersionId(),
                        source.getChecksumSha256(),
                        source.getContentType(),
                        source.getContentLength()))
                .toList();
        ContractOcrAnalysisTask analysisTask = new ContractOcrAnalysisTask(
                "1",
                analysisId.toString(),
                document.getJobPublicId().toString(),
                documentId.toString(),
                document.getUserId(),
                document.getPropertyId(),
                analysisSources);
        String taskPayload = json(analysisTask);
        ContractOcrAnalysis pendingAnalysis = ContractOcrAnalysis.queued(
                analysisId,
                documentId,
                document.getUserId(),
                adminUserId,
                taskPayload,
                now,
                now.plus(contractOcrAnalysisProperties.getTimeout()));
        document.markOcrAnalysisRequested();
        ContractOcrAnalysisDocument analysisDocument = ContractOcrAnalysisDocument.of(documentId, document.getUserId());
        contractOcrAnalysisDocumentRepository.save(analysisDocument);
        ContractOcrAnalysisOwner owner = contractOcrAnalysisOwnerRepository
                .findById(document.getUserId())
                .orElseGet(() -> ContractOcrAnalysisOwner.optionalAnalysis(document.getUserId()));
        owner.markOptionalAnalysis();
        // PostgreSQL 호환 trigger도 표식을 적재하므로 분석 INSERT 전에 문서·회원 표식 INSERT를 함께 확정한다.
        contractOcrAnalysisOwnerRepository.saveAndFlush(owner);
        ContractOcrAnalysis queuedAnalysis = contractOcrAnalysisRepository.save(pendingAnalysis);
        ContractOcrAnalysisRequestedEvent requestedEvent = new ContractOcrAnalysisRequestedEvent(analysisId);
        applicationEventPublisher.publishEvent(requestedEvent);
        return readAnalysisResponse(queuedAnalysis);
    }

    /** 삭제된 분석까지 포함해 ID 소유 여부를 확인한다. 늦게 온 신규 분석 callback을 기존 worker 경로로 잘못 보내지 않기 위한 조회다. */
    @Transactional(readOnly = true)
    public boolean ownsAttempt(UUID analysisId) {
        // 삭제된 새 분석의 callback을 legacy attempt로 잘못 보내지 않는다.
        return contractOcrAnalysisRepository.existsByAnalysisPublicId(analysisId);
    }

    /** 삭제되지 않은 문서임을 확인한 뒤 최신 분석을 현재 시각의 실효 상태로 제공한다. 분석 이력이 없으면 빈 결과다. */
    @Transactional(readOnly = true)
    public Optional<ContractOcrAnalysisResponse> findLatest(UUID documentId) {
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        if (!document.isOcrAnalysisRequested()) {
            return Optional.empty();
        }
        Optional<ContractOcrAnalysis> latestAnalysis =
                contractOcrAnalysisRepository
                        .findFirstByDocumentPublicIdAndDeletedAtIsNullOrderByContractOcrAnalysisIdDesc(documentId);
        return latestAnalysis.map(this::readAnalysisResponse);
    }

    /** 문서→분석 순서로 잠가 요청·삭제와 같은 순서로 직렬화한다. */
    @Transactional
    public ContractOcrClaimResponse claim(UUID analysisId, String invocationId) {
        Optional<ContractOcrAnalysis> claimCandidate = lock(analysisId);
        if (claimCandidate.isEmpty() || !claimCandidate.get().claim(invocationId, clock.instant())) {
            return new ContractOcrClaimResponse(ContractOcrClaimDecision.STOP, null);
        }
        return new ContractOcrClaimResponse(
                ContractOcrClaimDecision.PROCEED, claimCandidate.get().getDeadlineAt());
    }

    /** S3 검증 전 상태를 확인한다. 완료 트랜잭션에서 같은 조건을 다시 검사한다. */
    @Transactional(readOnly = true)
    public Optional<ContractOcrAnalysisTask> callbackTask(UUID analysisId, String invocationId) {
        Optional<ContractOcrAnalysis> callbackAnalysis =
                contractOcrAnalysisRepository.findByAnalysisPublicIdAndDeletedAtIsNull(analysisId);
        return callbackAnalysis
                .filter(analysis -> analysis.acceptsCallback(invocationId, clock.instant()))
                .filter(analysis -> {
                    Optional<ContractOcrDocument> activeDocument =
                            contractOcrDocumentRepository.findByDocumentPublicIdAndDeletedAtIsNull(
                                    analysis.getDocumentPublicId());
                    return activeDocument
                            .filter(document -> document.getDecisionStatus() != ContractOcrDecisionStatus.DISCARDED)
                            .isPresent();
                })
                .map(analysis -> read(analysis.getSourcePayloadJson(), ContractOcrAnalysisTask.class));
    }

    /** 비동기 listener가 실행되기 전에 삭제·만료됐다면 유료 실행을 제출하지 않는다. */
    @Transactional(readOnly = true)
    public Optional<ContractOcrAnalysisTask> dispatchTask(UUID analysisId) {
        Optional<ContractOcrAnalysis> dispatchAnalysis =
                contractOcrAnalysisRepository.findByAnalysisPublicIdAndDeletedAtIsNull(analysisId);
        return dispatchAnalysis
                .filter(analysis -> analysis.effectiveStatus(clock.instant()) == ContractOcrAnalysisState.QUEUED)
                .filter(analysis -> {
                    Optional<ContractOcrDocument> activeDocument =
                            contractOcrDocumentRepository.findByDocumentPublicIdAndDeletedAtIsNull(
                                    analysis.getDocumentPublicId());
                    return activeDocument
                            .filter(document -> document.getDecisionStatus() != ContractOcrDecisionStatus.DISCARDED)
                            .isPresent();
                })
                .map(analysis -> read(analysis.getSourcePayloadJson(), ContractOcrAnalysisTask.class));
    }

    /** 문서·분석 잠금을 획득하고 현재 invocation과 기한이 유효할 때만 검증된 제안값을 성공 결과로 기록한다. */
    @Transactional
    public void complete(UUID analysisId, String invocationId, ContractOcrDraftArtifact draftArtifact) {
        Optional<ContractOcrAnalysis> completionCandidate = lock(analysisId);
        completionCandidate.ifPresent(analysis -> {
            String draftPayload = json(draftArtifact);
            analysis.complete(invocationId, draftPayload, clock.instant());
        });
    }

    /** 문서·분석 잠금 안에서 현재 invocation의 실패만 반영해 다른 실행이나 이미 끝난 결과를 덮어쓰지 않는다. */
    @Transactional
    public void fail(UUID analysisId, String invocationId, String failureType) {
        Optional<ContractOcrAnalysis> failureCandidate = lock(analysisId);
        failureCandidate.ifPresent(analysis -> analysis.fail(invocationId, failureType, clock.instant()));
    }

    /** 외부 실행 제출 실패를 기록하되 이미 worker가 선점한 분석은 실패로 덮어쓰지 않는다. */
    @Transactional
    public void failDispatch(UUID analysisId) {
        Optional<ContractOcrAnalysis> dispatchCandidate = lock(analysisId);
        dispatchCandidate.ifPresent(analysis -> analysis.failDispatch(clock.instant()));
    }

    /** 문서 다음 분석 순서로 잠가 요청·삭제와 잠금 순서를 맞춘다. 분석 엔티티는 문서 잠금 뒤 처음 읽으며 삭제·반려된 대상은 제외한다. */
    private Optional<ContractOcrAnalysis> lock(UUID analysisId) {
        // 분석 entity는 문서 잠금 뒤 처음 읽는다. 선조회하면 기다리는 동안 바뀐 claim 상태가
        // persistence context에 남아 다른 invocation이 덮어쓸 수 있다.
        Optional<UUID> documentId = contractOcrAnalysisRepository.findDocumentId(analysisId);
        if (documentId.isEmpty()) {
            return Optional.empty();
        }
        Optional<ContractOcrDocument> lockedDocument =
                contractOcrDocumentRepository.findByDocumentPublicIdForUpdate(documentId.get());
        if (lockedDocument
                .filter(document -> document.getDecisionStatus() != ContractOcrDecisionStatus.DISCARDED)
                .isEmpty()) {
            return Optional.empty();
        }
        return contractOcrAnalysisRepository.findForUpdate(analysisId);
    }

    /** 저장된 제안값을 복원하고 현재 시각 기준 시간 초과를 응답에 반영한다. 이 조회는 DB 상태를 바꾸지 않는다. */
    private ContractOcrAnalysisResponse readAnalysisResponse(ContractOcrAnalysis analysis) {
        ContractOcrDraftArtifact draft = analysis.getResultJson() == null
                ? null
                : read(analysis.getResultJson(), ContractOcrDraftArtifact.class);
        ContractOcrAnalysisState status = analysis.effectiveStatus(clock.instant());
        return ContractOcrAnalysisResponse.of(
                analysis.getAnalysisPublicId(),
                analysis.getDocumentPublicId(),
                status,
                analysis.getDeadlineAt(),
                draft == null ? null : draft.values(),
                draft == null ? List.of() : draft.warnings(),
                status == ContractOcrAnalysisState.TIMED_OUT ? "WORKER_TIMEOUT" : analysis.getFailureType(),
                analysis.getRequestedAt());
    }

    /** 분석 요청·결과를 DB에 보관할 JSON으로 직렬화하며 실패하면 불완전한 기록을 남기지 않도록 예외를 전파한다. */
    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("OCR 분석 정보를 직렬화할 수 없습니다.", exception);
        }
    }

    /** 저장된 요청·결과 JSON을 필요한 계약 타입으로 복원하고 읽을 수 없는 데이터는 내부 처리 오류로 드러낸다. */
    private <T> T read(String json, Class<T> type) {
        try {
            if (type == ContractOcrDraftArtifact.class) {
                byte[] canonicalJson =
                        com.landy.contractocr.infra.serialization.ContractOcrLegacyBillingJson.canonicalDraft(
                                objectMapper, json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return objectMapper.readValue(canonicalJson, type);
            }
            return objectMapper.readValue(json, type);
        } catch (JacksonException exception) {
            throw new IllegalStateException("OCR 분석 정보를 읽을 수 없습니다.", exception);
        }
    }
}
