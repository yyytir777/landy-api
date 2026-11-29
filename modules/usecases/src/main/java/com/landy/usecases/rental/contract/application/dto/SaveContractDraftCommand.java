package com.landy.usecases.rental.contract.application.dto;

/**
 * 앱이 수정한 draft 값과 새로 저장할 client revision을 전달한다.
 */
public record SaveContractDraftCommand(int clientRevision, ContractDraftValues values) {}
