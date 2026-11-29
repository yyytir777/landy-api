package com.landy.core.rental.contract.application.dto;

/** 검수가 끝난 job 하나의 집계다. 결과 적재 트랜잭션이 돌려주고 호출자가 로그에 남긴다. */
public record ContractJobResult(int registeredCount, int failedCount) {}
