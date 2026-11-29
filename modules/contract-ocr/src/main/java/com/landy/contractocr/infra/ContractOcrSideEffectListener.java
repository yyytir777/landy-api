package com.landy.contractocr.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.application.ContractOcrRecoveryService;
import com.landy.contractocr.application.ContractOcrResultNotificationPort;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.entity.ContractOcrSource;
import com.landy.contractocr.domain.event.ContractOcrLegacyStorageReadyEvent;
import com.landy.contractocr.domain.event.ContractOcrResultReadyEvent;
import com.landy.contractocr.domain.event.ContractOcrStorageReadyEvent;
import com.landy.contractocr.domain.event.ContractOcrSubmittedEvent;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrSourceRepository;
import com.landy.contractocr.infra.slack.SlackContractOcrReviewNotifier;

/**
 * 커밋 후 외부 부수효과만 실행한다. DB 업무 결정은 이벤트 전달 성공에 의존하지 않는다.
 *
 * <p>사용자 경로(core)의 같은 리스너와 같은 시점·같은 실패 처리를 쓴다: 검수 대기 Slack 알림, 보존 적재 커밋과 실행 시작 시의
 * 후속 작업 회수, 결과 알림 즉시 발송. 회수가 실패해도 작업은 outbox에 남아 다음 신호나 관리자 storage 재시도로 회수한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractOcrSideEffectListener {

    private final ContractOcrRecoveryService contractOcrRecoveryService;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrSourceRepository contractOcrSourceRepository;
    private final SlackContractOcrReviewNotifier slackContractOcrReviewNotifier;
    private final ContractOcrResultNotificationPort contractOcrResultNotificationPort;

    /** 다시 검수를 기다리는 문서마다 검수 요청 Slack 알림을 보낸다. 이미 결정됐거나 삭제된 문서는 건너뛴다. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void submitted(ContractOcrSubmittedEvent event) {
        for (UUID documentId : event.documentIds()) {
            Optional<ContractOcrDocument> document =
                    contractOcrDocumentRepository.findByDocumentPublicIdAndDeletedAtIsNull(documentId);
            if (document.isEmpty() || document.get().getDecisionStatus() != ContractOcrDecisionStatus.PENDING) {
                continue;
            }
            try {
                List<ContractOcrSource> sources =
                        contractOcrSourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(
                                documentId);
                slackContractOcrReviewNotifier.notifySubmitted(documentId.toString(), sources.size());
            } catch (RuntimeException exception) {
                // 검수 대기 자체는 이미 저장됐다. Slack 실패로 접수를 되돌리거나 OCR을 대신 실행하지 않는다.
                log.error("계약서 검수 알림 실패: documentId={}; 관리자 검수 대기 목록에서 처리할 수 있습니다.", documentId, exception);
            }
        }
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void storageReady(ContractOcrStorageReadyEvent event) {
        recover();
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void started() {
        recoverLegacy();
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void legacyStorageReady(ContractOcrLegacyStorageReadyEvent event) {
        recoverLegacy();
    }

    /** 결과 알림이 업무 결정과 함께 커밋된 뒤 준비된 알림 outbox를 한 번 발송한다. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void resultReady(ContractOcrResultReadyEvent event) {
        try {
            contractOcrResultNotificationPort.dispatchReady(100);
        } catch (RuntimeException exception) {
            // 알림 outbox는 업무 결정과 함께 커밋됐다. 기존 일일 알림 Job이 다시 발송한다.
            log.warn("계약서 결과 알림 즉시 발송 실패", exception);
        }
    }

    private void recoverLegacy() {
        try {
            contractOcrRecoveryService.recoverLegacyPending(100);
        } catch (RuntimeException exception) {
            log.error("이전 계약서 worker 후속 작업 회수 실패; 관리자 storage 재시도로 회수할 수 있습니다.", exception);
        }
    }

    private void recover() {
        try {
            contractOcrRecoveryService.recoverPending(100);
        } catch (RuntimeException exception) {
            log.error("계약서 파일 작업 회수 실패; 관리자 storage 재시도로 회수할 수 있습니다.", exception);
        }
    }
}
