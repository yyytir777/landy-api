package com.landy.core.rental.tenant.domain.event;

/** 임대인이 등록한 세입자 계약이 soft delete되었음을 알린다. */
public record ContractDeletedEvent(Long tenantId, Long userId) {}
