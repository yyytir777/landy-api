package com.landy.core.rental.contract.domain.event;

/** 보존·삭제 작업을 적재한 트랜잭션이 끝나면 즉시 실행하도록 깨운다. 작업의 원본은 DB outbox다. */
public record ContractStorageReadyEvent() {}
