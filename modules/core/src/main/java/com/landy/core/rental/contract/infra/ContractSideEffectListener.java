package com.landy.core.rental.contract.infra;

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

import com.landy.core.rental.contract.application.ContractRecoveryService;
import com.landy.core.rental.contract.application.ContractResultNotifications;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.event.ContractResultReadyEvent;
import com.landy.core.rental.contract.domain.event.ContractStorageReadyEvent;
import com.landy.core.rental.contract.domain.event.ContractSubmittedEvent;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.rental.contract.infra.slack.SlackContractReviewNotifier;

/** 커밋 후 외부 부수효과만 실행한다. DB 업무 결정은 이벤트 전달 성공에 의존하지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractSideEffectListener {

    private final ContractRecoveryService contractRecoveryService;
    private final ContractDocumentRepository documentRepository;
    private final ContractSourceRepository sourceRepository;
    private final SlackContractReviewNotifier slackContractReviewNotifier;
    private final ContractResultNotifications contractResultNotifications;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void submitted(ContractSubmittedEvent event) {
        for (UUID documentId : event.documentIds()) {
            Optional<ContractDocument> document =
                    documentRepository.findByDocumentPublicIdAndDeletedAtIsNull(documentId);
            if (document.isEmpty() || document.get().getDecisionStatus() != ContractDecisionStatus.PENDING) {
                continue;
            }
            try {
                List<ContractSource> sources =
                        sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(documentId);
                slackContractReviewNotifier.notifySubmitted(documentId.toString(), sources.size());
            } catch (RuntimeException exception) {
                // 검수 대기 자체는 이미 저장됐다. Slack 실패로 접수를 되돌리거나 OCR을 대신 실행하지 않는다.
                log.error("계약서 검수 알림 실패: documentId={}; 관리자 검수 대기 목록에서 처리할 수 있습니다.", documentId, exception);
            }
        }
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void storageReady(ContractStorageReadyEvent event) {
        recover();
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void started() {
        recover();
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void resultReady(ContractResultReadyEvent event) {
        try {
            contractResultNotifications.dispatchReady(100);
        } catch (RuntimeException exception) {
            // 알림 outbox는 업무 결정과 함께 커밋됐다. 기존 일일 알림 Job이 다시 발송한다.
            log.warn("계약서 결과 알림 즉시 발송 실패", exception);
        }
    }

    private void recover() {
        try {
            contractRecoveryService.recoverPending(100);
        } catch (RuntimeException exception) {
            log.error("계약서 파일 작업 회수 실패; 관리자 storage 재시도로 회수할 수 있습니다.", exception);
        }
    }
}
