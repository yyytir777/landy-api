package com.landy.contractocr.domain.type;

/** 계약서 초안의 임대료 청구 주기다. 초안 JSON·등록 영수증 payload와 관리자 요청·응답의 값이며 상수를 공개 계약(usecases)과 같게 둔다. */
public enum ContractOcrBillingCycle {
    MONTHLY,
    ONE_TIME
}
