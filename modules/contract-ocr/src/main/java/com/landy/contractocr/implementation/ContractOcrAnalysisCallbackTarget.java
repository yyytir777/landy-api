package com.landy.contractocr.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;

/** 신규 분석 callback은 제안값과 analysis 상태만 갱신한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrAnalysisCallbackTarget implements ContractOcrCallbackTarget {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager;
    private final ContractOcrAnalysisCompletion completion;

    /** 신규 분석의 invocation을 선점해 같은 분석을 다른 worker가 중복 실행하지 못하게 한다. */
    @Override
    public ContractOcrClaimResponse claim(UUID id, ContractOcrClaimCommand command) {
        return contractOcrAnalysisManager.claim(id, command.invocationId());
    }

    /** 신규 분석 산출물을 검증하고 제안값으로 기록한다. 문서 등록이나 임차인 생성으로 이어지지 않는다. */
    @Override
    public void complete(UUID id, ContractOcrAnalysisCompletionCommand command) {
        completion.complete(id, command);
    }

    /** 신규 분석의 현재 invocation에 실패 유형을 기록하도록 전달하고 계약서 자체의 결정 상태는 유지한다. */
    @Override
    public void fail(UUID id, ContractOcrFailureCommand command) {
        contractOcrAnalysisManager.fail(
                id, command.invocationId(), command.errorType().name());
    }
}
