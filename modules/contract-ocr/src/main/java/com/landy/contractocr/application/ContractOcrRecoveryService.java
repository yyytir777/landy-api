package com.landy.contractocr.application;

import java.util.List;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrLegacyActionMessage;
import com.landy.contractocr.application.dto.ContractOcrLegacyStorageMessage;
import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrJobResultNotifier;
import com.landy.contractocr.implementation.ContractOcrLegacyActionProcessor;
import com.landy.contractocr.implementation.ContractOcrLegacyActionRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyAttemptReconciler;
import com.landy.contractocr.implementation.ContractOcrLegacyPromotionProcessor;
import com.landy.contractocr.implementation.ContractOcrLegacyPromotionRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyRecoveryEligibility;
import com.landy.contractocr.implementation.ContractOcrRecoveryPolicy;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxRecorder;
import com.landy.contractocr.implementation.ContractOcrStorageProcessor;

/**
 * 주기 작업 없이 계약서 후속 작업을 회수한다. 이 모듈을 포함한 실행 문맥의 시작 이벤트·보존 적재 이벤트와 관리자 storage
 * 재시도가 호출하며, 실패는 durable outbox에 남고 기존 availableAt/backoff와 방치 선점 회수 규칙을 따른다.
 *
 * <p>일반 파일 이벤트는 업로드·검수 파티션만 처리한다. 이전 worker 신호·기동·명시적 재시도는 중립 표에 남은 이전 실행이 있을
 * 때만 호환 회수를 먼저 수행한다. 파일·결과 알림·만료 영수증은 사용자 경로(core)와 같은 행을 같은 규칙으로 처리한다.
 */
@Service
@RequiredArgsConstructor
public class ContractOcrRecoveryService {

    private final ContractOcrRecoveryPolicy contractOcrRecoveryPolicy;
    private final ContractOcrLegacyRecoveryEligibility contractOcrLegacyRecoveryEligibility;
    private final ContractOcrLegacyPromotionRecorder contractOcrLegacyPromotionRecorder;
    private final ContractOcrLegacyPromotionProcessor contractOcrLegacyPromotionProcessor;
    private final ContractOcrLegacyAttemptReconciler contractOcrLegacyAttemptReconciler;
    private final ContractOcrLegacyActionRecorder contractOcrLegacyActionRecorder;
    private final ContractOcrLegacyActionProcessor contractOcrLegacyActionProcessor;
    private final ContractOcrStorageOutboxRecorder contractOcrStorageOutboxRecorder;
    private final ContractOcrStorageProcessor contractOcrStorageProcessor;
    private final ContractOcrJobResultNotifier contractOcrJobResultNotifier;
    private final ContractOcrIdempotencyExecutor contractOcrIdempotencyExecutor;

    /**
     * 일반 파일 작업을 한 번에 최대 100건씩, 최대 10회 회수한다. 반환값은 실패를 포함한 파일 작업 선점 수이며 결과 알림 회수 건수는
     * 포함하지 않는다. 이전 worker의 attempt·자동 등록 표에는 접근하지 않는다.
     */
    public int recoverPending(int batchSize) {
        int maxRounds = contractOcrRecoveryPolicy.roundsFor(batchSize);
        int processedStorageCount = 0;
        for (int round = 0; round < maxRounds; round++) {
            int processedInRound = dispatchStorage(batchSize);
            processedStorageCount += processedInRound;
            if (processedInRound < batchSize) {
                break;
            }
        }
        contractOcrJobResultNotifier.reconcileUnnotified(batchSize);
        contractOcrIdempotencyExecutor.deleteExpired(batchSize);
        return processedStorageCount;
    }

    /** 이전 worker 신호·기동·명시적 재시도에서만 중립 표의 잔여 작업을 확인하고 호환 작업을 먼저 회수한다. */
    public int recoverLegacyPending(int batchSize) {
        int maxRounds = contractOcrRecoveryPolicy.roundsFor(batchSize);
        int processedStorageCount = 0;
        if (contractOcrLegacyRecoveryEligibility.hasPendingLegacyWork()) {
            for (int round = 0; round < maxRounds; round++) {
                int processedInRound = dispatchAttemptPromotions(batchSize);
                processedStorageCount += processedInRound;
                if (processedInRound < batchSize) {
                    break;
                }
            }
            contractOcrLegacyAttemptReconciler.reconcileExpiredAttempts(batchSize);
            List<ContractOcrLegacyActionMessage> claimedActions = contractOcrLegacyActionRecorder.claim(batchSize);
            for (ContractOcrLegacyActionMessage claimedAction : claimedActions) {
                contractOcrLegacyActionProcessor.execute(claimedAction);
            }
        }
        return processedStorageCount + recoverPending(batchSize);
    }

    /** 이전 worker 실행의 보존 작업 한 묶음을 선점해 처리한다. 반환값은 성공 수가 아니라 실패를 포함한 선점 건수다. */
    private int dispatchAttemptPromotions(int batchSize) {
        List<ContractOcrLegacyStorageMessage> claimedPromotions = contractOcrLegacyPromotionRecorder.claim(batchSize);
        for (ContractOcrLegacyStorageMessage claimedPromotion : claimedPromotions) {
            contractOcrLegacyPromotionProcessor.execute(claimedPromotion);
        }
        return claimedPromotions.size();
    }

    /** 사용자·관리자 보존·삭제 작업 한 묶음을 선점해 처리한다. 반환값은 성공 수가 아니라 실패를 포함한 선점 건수다. */
    private int dispatchStorage(int batchSize) {
        List<ContractOcrStorageMessage> claimedStorageOperations = contractOcrStorageOutboxRecorder.claim(batchSize);
        for (ContractOcrStorageMessage claimedStorageOperation : claimedStorageOperations) {
            contractOcrStorageProcessor.execute(claimedStorageOperation);
        }
        return claimedStorageOperations.size();
    }
}
