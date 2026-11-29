package com.landy.contractocr.implementation;

import java.util.UUID;

import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimResponse;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;

/** worker HTTP 계약을 신규 분석 또는 이전 attempt의 업무 작업에 연결한다. */
public interface ContractOcrCallbackTarget {

    /** 선택된 처리 흐름에서 invocation의 실행 가능 여부를 판정하고 진행·중단 및 기한 정보를 돌려준다. */
    ContractOcrClaimResponse claim(UUID id, ContractOcrClaimCommand command);

    /** 선택된 처리 흐름의 산출물 검증과 완료 반영을 수행한다. 신규 분석과 기존 계약서 작업은 서로의 상태를 변경하지 않는다. */
    void complete(UUID id, ContractOcrAnalysisCompletionCommand command);

    /** 선택된 처리 흐름에서 현재 invocation에 해당하는 실패를 반영한다. */
    void fail(UUID id, ContractOcrFailureCommand command);
}
