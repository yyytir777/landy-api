package com.landy.usecases.rental.contract.application.dto;

/**
 * draft warning이 어떤 임차인 후보 필드에 대한 것인지 표현한다.
 */
public enum ContractDraftField {
    name,
    roomNumber,
    phone,
    rentPrice,
    maintenanceFee,
    depositAmount,
    paymentDay,
    /**
     * 기존 OCR warning field에 추가된 청구 시점. PREPAID는 귀속월 당월, POSTPAID는 다음 달의
     * paymentDay를 월말 보정한 dueDate를 뜻한다.
     */
    billingTiming,
    /** 기존 OCR warning field에 추가된 임대료 청구 주기(MONTHLY·ONE_TIME). */
    rentBillingCycle,
    startDate,
    endDate
}
