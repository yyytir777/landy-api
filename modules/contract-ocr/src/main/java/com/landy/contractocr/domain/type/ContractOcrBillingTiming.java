package com.landy.contractocr.domain.type;

/**
 * 계약서 초안의 청구 시점이다. 초안 JSON·등록 영수증 payload와 관리자 요청·응답의 값이다.
 *
 * <p>PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달의 납부일을 뜻한다. 상수를 공개 계약(usecases)과 같게 둔다.
 */
public enum ContractOcrBillingTiming {
    PREPAID,
    POSTPAID
}
