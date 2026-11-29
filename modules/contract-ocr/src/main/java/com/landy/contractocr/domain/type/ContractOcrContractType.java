package com.landy.contractocr.domain.type;

/**
 * 계약서 초안의 임차인 계약 유형이다. 초안 JSON·등록 영수증 payload와 관리자 요청·응답의 값이다.
 *
 * <p>저장된 초안과 영수증 해시가 이 이름으로 직렬화되어 있으므로 상수를 공개 계약(usecases)과 같게 둔다.
 */
public enum ContractOcrContractType {
    ROOM,
    COMMERCIAL,
    PARKING,
    OTHERS
}
