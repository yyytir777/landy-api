package com.landy.contractocr.application;

/** 관리자가 명시적으로 요청한 선택 분석을 외부 worker에 전달하는 출력 포트다. */
public interface ContractOcrAnalysisInvoker {

    void invoke(ContractOcrAnalysisTask task);
}
