package com.landy.admin.domain.event;

/** 관리자가 임대인의 세입자 계약을 soft delete했음을 알린다. 커밋 뒤 임대인 세입자 수 동기화가 이 신호를 받는다. */
public record AdminContractDeletedEvent(Long tenantId, Long userId) {}
