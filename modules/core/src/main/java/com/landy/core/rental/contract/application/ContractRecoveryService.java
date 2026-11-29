package com.landy.core.rental.contract.application;

import java.util.List;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.dto.ContractStorageMessage;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractJobResultNotifier;
import com.landy.core.rental.contract.implementation.ContractRecoveryPolicy;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxRecorder;
import com.landy.core.rental.contract.implementation.ContractStorageProcessor;

/**
 * 주기 작업 없이 보존·삭제와 결과 알림·멱등 영수증의 후속 작업을 회수한다.
 * 사용자 경로의 시작 이벤트와 사용자 경로가 적재한 새 작업 이벤트가 호출한다. 실패는 durable outbox에 남고 기존 availableAt/backoff와
 * stale 선점 규칙을 유지한다. 관리자 대행 탈퇴·관리자 재시도·배포 전에 시작한 worker 실행의 회수는 같은 outbox를 같은 규칙으로
 * contract-ocr 회수가 처리하며, 두 회수는 서로의 신호로 깨어나지 않고 처리 시점만 다르다(docs/CONTRACTS.md).
 */
@Service
@RequiredArgsConstructor
public class ContractRecoveryService {

    private final ContractRecoveryPolicy contractRecoveryPolicy;
    private final ContractStorageOutboxRecorder contractStorageOutboxRecorder;
    private final ContractStorageProcessor contractStorageProcessor;
    private final ContractJobResultNotifier contractJobResultNotifier;
    private final ContractIdempotencyExecutor contractIdempotencyExecutor;

    /** 한 번에 최대 100건씩, 최대 10회 처리해 요청이나 시작 이벤트가 무한히 점유되지 않게 한다. 반환값은 실패를 포함한 파일 작업 시도 수이며 결과 알림 회수 건수는 포함하지 않는다. */
    public int recoverPending(int batchSize) {
        int maxRounds = contractRecoveryPolicy.roundsFor(batchSize);
        int processedStorageCount = 0;
        for (int round = 0; round < maxRounds; round++) {
            int processedInRound = dispatchStorage(batchSize);
            processedStorageCount += processedInRound;
            if (processedInRound < batchSize) {
                break;
            }
        }
        contractJobResultNotifier.reconcileUnnotified(batchSize);
        contractIdempotencyExecutor.deleteExpired(batchSize);
        return processedStorageCount;
    }

    /**
     * 한 묶음을 선점해 파일 보존·삭제를 시도한다. 반환값은 성공 수가 아니라 실패를 포함한 선점 건수다. 남은 적체는 지표가 조회 시점에
     * DB에서 직접 읽는다.
     */
    private int dispatchStorage(int batchSize) {
        List<ContractStorageMessage> claimedStorageOperations = contractStorageOutboxRecorder.claim(batchSize);
        for (ContractStorageMessage claimedStorageOperation : claimedStorageOperations) {
            contractStorageProcessor.execute(claimedStorageOperation);
        }
        return claimedStorageOperations.size();
    }
}
