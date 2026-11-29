package com.landy.contractocr.infra;

import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.application.ContractOcrAnalysisInvoker;
import com.landy.contractocr.application.ContractOcrAnalysisTask;
import com.landy.contractocr.domain.event.ContractOcrAnalysisRequestedEvent;
import com.landy.contractocr.implementation.ContractOcrAnalysisManager;

/** 요청 커밋 뒤에만 유료 Lambda를 제출한다. 프로세스 중단은 조회 timeout과 수동 재요청으로 복구한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ContractOcrAnalysisRequestedListener {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager;
    private final ObjectProvider<ContractOcrAnalysisInvoker> invokers;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void invoke(ContractOcrAnalysisRequestedEvent event) {
        Optional<ContractOcrAnalysisTask> task = contractOcrAnalysisManager.dispatchTask(event.analysisId());
        if (task.isEmpty()) {
            return;
        }
        try {
            ContractOcrAnalysisInvoker analysisInvoker = invokers.getObject();
            analysisInvoker.invoke(task.get());
        } catch (RuntimeException exception) {
            contractOcrAnalysisManager.failDispatch(event.analysisId());
            // provider 예외 문자열에는 요청·자격 정보가 있을 수 있어 식별자와 종류만 남긴다.
            log.warn(
                    "[ContractOcrAnalysis] invoke failed: analysisId={}, exceptionType={}",
                    event.analysisId(),
                    exception.getClass().getSimpleName());
        }
    }
}
