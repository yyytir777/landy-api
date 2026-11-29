package com.landy.admin.domain.type;

/** 임차인 계약의 이용 유형이다. {@code tenants.contract_type} 저장값이자 관리자 요청 값이며 상수를 core와 같게 둔다. */
public enum AdminContractType {
    ROOM,
    COMMERCIAL,
    PARKING,
    OTHERS
}
