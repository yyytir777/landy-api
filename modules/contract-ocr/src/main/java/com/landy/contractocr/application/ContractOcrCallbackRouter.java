package com.landy.contractocr.application;

import java.util.UUID;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;
import com.landy.contractocr.implementation.ContractOcrCallbackTarget;
import com.landy.contractocr.implementation.ContractOcrCallbackTargetSelector;

/** 동일 worker HTTP 계약을 유지하고 선택된 신규/legacy callback 작업을 실행한다. */
@Service
@RequiredArgsConstructor
public class ContractOcrCallbackRouter {

    private final ContractOcrCallbackTargetSelector contractOcrCallbackTargetSelector;

    /** worker가 전달한 attempt ID의 소유 흐름을 선택해 신규 분석과 기존 계약서 처리의 선점 계약을 함께 지원한다. */
    public ContractOcrClaimResponse claim(String attemptPublicId, ContractOcrClaimCommand command) {
        UUID attemptId = UUID.fromString(attemptPublicId);
        ContractOcrCallbackTarget callbackTarget = contractOcrCallbackTargetSelector.select(attemptId);
        return callbackTarget.claim(attemptId, command);
    }

    /** 동일한 완료 HTTP 계약을 attempt 소유 흐름으로 연결해 새 분석 결과와 기존 worker 결과를 각각 처리한다. */
    public void completeAnalysis(String attemptPublicId, ContractOcrAnalysisCompletionCommand command) {
        UUID attemptId = UUID.fromString(attemptPublicId);
        ContractOcrCallbackTarget callbackTarget = contractOcrCallbackTargetSelector.select(attemptId);
        callbackTarget.complete(attemptId, command);
    }

    /** attempt 소유 흐름에 실패 통지를 전달해 신규 분석과 기존 계약서 작업의 상태 전이 규칙을 분리한다. */
    public void fail(String attemptPublicId, ContractOcrFailureCommand command) {
        UUID attemptId = UUID.fromString(attemptPublicId);
        ContractOcrCallbackTarget callbackTarget = contractOcrCallbackTargetSelector.select(attemptId);
        callbackTarget.fail(attemptId, command);
    }
}
