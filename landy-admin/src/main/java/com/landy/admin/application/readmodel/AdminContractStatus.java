package com.landy.admin.application.readmodel;

/** 서울 날짜 기준으로 계약 기간에서 계산하는 검색 조건이다. DB에 저장하는 도메인 상태가 아니다. */
public enum AdminContractStatus {
    UPCOMING,
    ACTIVE,
    ENDED
}
