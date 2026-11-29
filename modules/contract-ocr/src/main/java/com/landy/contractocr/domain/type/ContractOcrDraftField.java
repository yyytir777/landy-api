package com.landy.contractocr.domain.type;

/**
 * 초안 warning이 어떤 임차인 후보 필드에 대한 것인지 나타낸다.
 *
 * <p>초안 JSON과 관리자 응답의 {@code warnings[].field} 값이다. 소문자 camel 상수 이름이 그대로 저장·응답되므로 공개
 * 계약(usecases)과 같게 둔다.
 */
public enum ContractOcrDraftField {
    name,
    roomNumber,
    phone,
    rentPrice,
    maintenanceFee,
    depositAmount,
    paymentDay,
    /** 청구 시점. PREPAID는 귀속월 당월, POSTPAID는 다음 달의 paymentDay를 월말 보정한 dueDate를 뜻한다. */
    billingTiming,
    /** 임대료 청구 주기(MONTHLY·ONE_TIME). */
    rentBillingCycle,
    startDate,
    endDate
}
