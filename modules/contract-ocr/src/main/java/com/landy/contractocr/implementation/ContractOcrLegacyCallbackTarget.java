package com.landy.contractocr.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;

/** 배포 전에 시작한 worker의 claim·보존 완료·실패 경로를 계속 지원한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyCallbackTarget implements ContractOcrCallbackTarget {

    private final ContractOcrLegacyClaimRecorder claims;
    private final ContractOcrLegacyCompletion completion;
    private final ContractOcrLegacyCallbackRecorder callbacks;

    /** 배포 전에 시작한 기존 worker의 invocation을 이전 선점 규칙으로 처리해 진행·중단 응답을 유지한다. */
    @Override
    public ContractOcrClaimResponse claim(UUID id, ContractOcrClaimCommand command) {
        return claims.claim(id, command.invocationId());
    }

    /** 기존 worker의 통합 분석 완료 요청을 산출물 검증·보존 흐름에 연결해 진행 중 작업의 호환성을 유지한다. */
    @Override
    public void complete(UUID id, ContractOcrAnalysisCompletionCommand command) {
        completion.completeAnalysis(id, command);
    }

    /** 기존 worker의 실패 통지를 callback 기록 단계에 전달해 종전 재시도·실패 전이 규칙을 유지한다. */
    @Override
    public void fail(UUID id, ContractOcrFailureCommand command) {
        callbacks.recordFailure(id, command);
    }
}
