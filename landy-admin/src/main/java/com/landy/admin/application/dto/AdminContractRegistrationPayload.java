package com.landy.admin.application.dto;

import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;

/** 건물 선택이 있는 관리자 등록에만 사용하는 영수증 해시 입력이다. 기존 등록 JSON은 그대로 유지한다. */
public record AdminContractRegistrationPayload(
        ContractOcrRegistrationPayload registration, AdminContractPropertySelection propertySelection) {}
