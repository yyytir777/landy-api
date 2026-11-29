package com.landy.contractocr.implementation;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.application.ContractOcrLegacyAutoRegistrationPort;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRegistrationRejectedException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;
import com.landy.contractocr.infra.slack.SlackContractOcrLegacyOpsNotifier;

/**
 * 이전 manual worker 버전에서 확정한 action outbox만 회수한다. 신규 관리자 등록은 이 경로를 쓰지 않는다.
 * 기존 worker 모드의 OCR 결과를 임의로 자동 등록하지 않도록 당시 processing-mode 구분을 유지한다.
 * REVIEW_REQUIRED 확정 뒤 action outbox가 호출하며, 필수 값 누락·상태 불일치 등으로
 * 등록이 거부되면 문서를 REVIEW_REQUIRED로 남겨 관리자 검수 대기열로 넘긴다.
 * 그 밖의 RuntimeException은 outbox가 재시도하고 idempotency key는 attempt당 고정해 중복 등록을 막는다.
 *
 * <p>임차인 등록은 {@link ContractOcrLegacyAutoRegistrationPort}가 수행한다. 업무 거절은 등록 포트가
 * {@link ContractOcrException} 또는 {@link ContractOcrRegistrationRejectedException}으로 알리고, 접수 포화·저장소 장애 같은
 * 재시도 신호({@code ContractOcrRetryableException})와 초안 파일 오류는 거절로 분류하지 않는다.
 */
@Slf4j
@Component
public class ContractOcrLegacyAutoRegistrar {

    private static final String IDEMPOTENCY_PREFIX = "manual-auto-";

    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrDraftArtifactReader contractOcrDraftArtifactReader;
    private final ContractOcrLegacyAutoRegistrationPort contractOcrLegacyAutoRegistrationPort;
    private final ContractOcrJobResultNotifier contractOcrJobResultNotifier;
    private final SlackContractOcrLegacyOpsNotifier slackContractOcrLegacyOpsNotifier;
    private final boolean enabled;

    public ContractOcrLegacyAutoRegistrar(
            ContractOcrDocumentRepository contractOcrDocumentRepository,
            ContractOcrDraftArtifactReader contractOcrDraftArtifactReader,
            ContractOcrLegacyAutoRegistrationPort contractOcrLegacyAutoRegistrationPort,
            ContractOcrJobResultNotifier contractOcrJobResultNotifier,
            SlackContractOcrLegacyOpsNotifier slackContractOcrLegacyOpsNotifier,
            @Value("${contract.legacy-processing-mode:${contract.processing-mode:${CONTRACT_PROCESSING_MODE:manual}}}")
                    String workerMode) {
        this.contractOcrDocumentRepository = contractOcrDocumentRepository;
        this.contractOcrDraftArtifactReader = contractOcrDraftArtifactReader;
        this.contractOcrLegacyAutoRegistrationPort = contractOcrLegacyAutoRegistrationPort;
        this.contractOcrJobResultNotifier = contractOcrJobResultNotifier;
        this.slackContractOcrLegacyOpsNotifier = slackContractOcrLegacyOpsNotifier;
        this.enabled = "manual".equals(workerMode);
    }

    /**
     * 등록 시도 후 job 결과 노티파이어를 호출해, 이 document가 job의 마지막이었다면 집계 푸시가 나간다
     * (앱은 진행 화면 없이 푸시로 결과를 받는 UX).
     * 등록 거부는 관리자 조치가 필요한 상태이므로 REVIEW_REQUIRED + PENDING으로 유지하고 Slack으로 경고한다.
     * 이미 결정된 문서로 재진입해도 결과 노티파이어를 다시 평가해 크래시 직후의 미발송 결과를 회수한다.
     */
    public void tryRegister(UUID documentId, UUID attemptId, ContractOcrArtifactReference draftReference) {
        if (!enabled) {
            return;
        }
        ContractOcrDocument document = contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .orElse(null);
        if (document == null) {
            return;
        }
        if (document.getDecisionStatus() != ContractOcrDecisionStatus.PENDING) {
            contractOcrJobResultNotifier.notifyIfSettled(document.getJobPublicId());
            return;
        }
        try {
            ContractOcrDraftArtifact draftArtifact = contractOcrDraftArtifactReader.read(draftReference);
            ContractOcrRegistrationPayload payload = new ContractOcrRegistrationPayload(draftArtifact.values(), true);
            contractOcrLegacyAutoRegistrationPort.register(
                    document.getUserId(),
                    document.getJobPublicId(),
                    documentId,
                    IDEMPOTENCY_PREFIX + attemptId,
                    payload);
            log.info("[ContractManual] 자동 임차인 등록 완료: documentId={}, attemptId={}", documentId, attemptId);
        } catch (ContractOcrException exception) {
            rejected(documentId, exception.getErrorCode().name());
        } catch (ContractOcrRegistrationRejectedException exception) {
            rejected(documentId, exception.getReason());
        }
        contractOcrJobResultNotifier.notifyIfSettled(document.getJobPublicId());
    }

    /** 등록 거절은 관리자 검수 대기로 남기고 거절한 오류 코드 이름을 운영 채널에 알린다. */
    private void rejected(UUID documentId, String code) {
        log.warn("[ContractManual] 자동 등록 불가: documentId={}, code={}", documentId, code);
        slackContractOcrLegacyOpsNotifier.notifyAutoRegisterFallback(documentId.toString(), code);
    }
}
